package com.biyelunwen.iaas.security;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.List;

@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String TOKEN_REDIS_PREFIX = "iaas:auth:token:";
    public static final String USER_TOKENS_REDIS_PREFIX = "iaas:auth:user_tokens:";
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(ObjectProvider<JwtTokenProvider> jwtTokenProvider,
                           ObjectProvider<StringRedisTemplate> stringRedisTemplate,
                           ObjectProvider<ObjectMapper> objectMapper) {
        this.jwtTokenProvider = jwtTokenProvider.getIfAvailable();
        this.stringRedisTemplate = stringRedisTemplate.getIfAvailable();
        this.objectMapper = objectMapper.getIfAvailable(ObjectMapper::new);
    }

    public boolean isReady() {
        return jwtTokenProvider != null && stringRedisTemplate != null;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (!StringUtils.hasText(token)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        Claims claims = jwtTokenProvider.parseToken(token);
        String jti = claims.getId();
        if (!StringUtils.hasText(jti)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        String sessionJson = stringRedisTemplate.opsForValue().get(TOKEN_REDIS_PREFIX + jti);
        if (!StringUtils.hasText(sessionJson)) {
            cleanupStaleUserTokenIndex(claims.get("userId"), jti);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "登录会话已注销或过期");
        }

        UserSession session;
        try {
            session = objectMapper.readValue(sessionJson, UserSession.class);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "登录会话解析失败");
        }
        session.setJti(jti);
        checkRoles(handlerMethod, session);
        checkPermissions(handlerMethod, session);
        UserContextHolder.set(session);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UserContextHolder.clear();
    }

    private void cleanupStaleUserTokenIndex(Object userIdClaim, String jti) {
        if (userIdClaim == null || !StringUtils.hasText(jti)) {
            return;
        }
        SetOperations<String, String> setOps = stringRedisTemplate.opsForSet();
        if (setOps != null) {
            setOps.remove(USER_TOKENS_REDIS_PREFIX + userIdClaim, jti);
        }
    }

    private void checkRoles(HandlerMethod handlerMethod, UserSession session) {
        RequireRoles requireRoles = resolveAnnotation(handlerMethod, RequireRoles.class);
        if (requireRoles == null || requireRoles.value().length == 0) {
            return;
        }
        boolean matched = Arrays.stream(requireRoles.value())
                .anyMatch(role -> role.equalsIgnoreCase(session.getRoleCode()));
        if (!matched) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private void checkPermissions(HandlerMethod handlerMethod, UserSession session) {
        RequirePermissions requirePermissions = resolveAnnotation(handlerMethod, RequirePermissions.class);
        if (requirePermissions == null || requirePermissions.value().length == 0) {
            return;
        }
        List<String> held = session.getPermissions() == null ? List.of() : session.getPermissions();
        boolean hasAll = Arrays.stream(requirePermissions.value()).allMatch(held::contains);
        if (!hasAll) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private <A extends Annotation> A resolveAnnotation(HandlerMethod handlerMethod, Class<A> annotationClass) {
        A methodAnn = handlerMethod.getMethodAnnotation(annotationClass);
        if (methodAnn != null) {
            return methodAnn;
        }
        return handlerMethod.getBeanType().getAnnotation(annotationClass);
    }
}
