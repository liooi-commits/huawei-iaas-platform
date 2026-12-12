package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.LoginRequest;
import com.biyelunwen.iaas.entity.SysRole;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.SysPermissionMapper;
import com.biyelunwen.iaas.mapper.SysRoleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.ClientIpResolver;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.LoginRateLimiter;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.LoginVO;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import com.biyelunwen.iaas.vo.UserInfoVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Service
public class AuthService {

    private final SysUserMapper sysUserMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysPermissionMapper sysPermissionMapper;
    private final QuotaService quotaService;
    private final BCryptPasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final JwtProperties jwtProperties;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final IaasProperties iaasProperties;
    private final LoginRateLimiter loginRateLimiter;

    public AuthService(SysUserMapper sysUserMapper,
                       SysRoleMapper sysRoleMapper,
                       SysPermissionMapper sysPermissionMapper,
                       QuotaService quotaService,
                       BCryptPasswordEncoder passwordEncoder,
                       JwtTokenProvider jwtTokenProvider,
                       JwtProperties jwtProperties,
                       StringRedisTemplate stringRedisTemplate,
                       ObjectMapper objectMapper) {
        this(sysUserMapper, sysRoleMapper, sysPermissionMapper, quotaService, passwordEncoder,
                jwtTokenProvider, jwtProperties, stringRedisTemplate, objectMapper, null, null);
    }

    @Autowired
    public AuthService(SysUserMapper sysUserMapper,
                       SysRoleMapper sysRoleMapper,
                       SysPermissionMapper sysPermissionMapper,
                       QuotaService quotaService,
                       BCryptPasswordEncoder passwordEncoder,
                       JwtTokenProvider jwtTokenProvider,
                       JwtProperties jwtProperties,
                       StringRedisTemplate stringRedisTemplate,
                       ObjectMapper objectMapper,
                       @Autowired(required = false) IaasProperties iaasProperties,
                       @Autowired(required = false) LoginRateLimiter loginRateLimiter) {
        this.sysUserMapper = sysUserMapper;
        this.sysRoleMapper = sysRoleMapper;
        this.sysPermissionMapper = sysPermissionMapper;
        this.quotaService = quotaService;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.jwtProperties = jwtProperties;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.iaasProperties = iaasProperties;
        this.loginRateLimiter = loginRateLimiter != null
                ? loginRateLimiter
                : new LoginRateLimiter(iaasProperties, new CloudProperties(), stringRedisTemplate);
    }

    public LoginVO login(LoginRequest request) {
        UserContextHolder.clear();
        String trimmedUsername = request.getUsername().trim();
        String clientIp = resolveCurrentClientIp();
        loginRateLimiter.checkAllowed(trimmedUsername, clientIp);

        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, trimmedUsername)
        );
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            loginRateLimiter.recordFailure(trimmedUsername, clientIp);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "账号已被禁用，请联系管理员");
        }
        loginRateLimiter.recordSuccess(trimmedUsername, clientIp);

        SysRole role = sysRoleMapper.selectById(user.getRoleId());
        String roleCode = role != null ? role.getRoleCode() : "USER";
        String roleName = role != null ? role.getRoleName() : "普通实训用户";
        List<String> permissions = sysPermissionMapper.selectPermCodesByRoleId(user.getRoleId());
        if (permissions == null) {
            permissions = Collections.emptyList();
        }

        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(
                user.getId(), user.getUsername(), roleCode
        );

        UserSession session = UserSession.builder()
                .jti(generated.jti())
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .roleCode(roleCode)
                .permissions(permissions)
                .build();

        try {
            String sessionJson = objectMapper.writeValueAsString(session);
            stringRedisTemplate.opsForValue().set(
                    AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti(),
                    sessionJson,
                    jwtProperties.getExpirationSeconds(),
                    TimeUnit.SECONDS
            );
            registerUserTokenIndex(user.getId(), generated.jti(), jwtProperties.getExpirationSeconds());
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "会话序列化失败");
        }

        QuotaUsageVO quota;
        UserContextHolder.set(session);
        try {
            quota = quotaService.getQuotaUsage(user.getId(), user.getUsername(), user.getNickname());
        } finally {
            UserContextHolder.clear();
        }
        UserInfoVO userInfo = UserInfoVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .email(user.getEmail())
                .roleCode(roleCode)
                .roleName(roleName)
                .permissions(permissions)
                .quota(quota)
                .build();

        return LoginVO.builder()
                .token(generated.token())
                .expiresIn(generated.expiresIn())
                .userInfo(userInfo)
                .build();
    }

    public void logout() {
        UserSession session = UserContextHolder.requireCurrentUser();
        if (session.getJti() != null) {
            stringRedisTemplate.delete(AuthInterceptor.TOKEN_REDIS_PREFIX + session.getJti());
            if (session.getUserId() != null) {
                SetOperations<String, String> setOps = stringRedisTemplate.opsForSet();
                if (setOps != null) {
                    String userTokensKey = AuthInterceptor.USER_TOKENS_REDIS_PREFIX + session.getUserId();
                    setOps.remove(userTokensKey, session.getJti());
                    Set<String> remaining = setOps.members(userTokensKey);
                    if (remaining == null || remaining.isEmpty()) {
                        stringRedisTemplate.delete(userTokensKey);
                    }
                }
            }
        }
    }

    public void revokeUserTokens(Long userId) {
        if (userId == null) {
            return;
        }
        String userTokensKey = AuthInterceptor.USER_TOKENS_REDIS_PREFIX + userId;
        SetOperations<String, String> setOps = stringRedisTemplate.opsForSet();
        if (setOps != null) {
            Set<String> jtis = setOps.members(userTokensKey);
            if (!CollectionUtils.isEmpty(jtis)) {
                List<String> tokenKeys = jtis.stream()
                        .map(jti -> AuthInterceptor.TOKEN_REDIS_PREFIX + jti)
                        .toList();
                stringRedisTemplate.delete(tokenKeys);
            }
        }
        stringRedisTemplate.delete(userTokensKey);
    }

    private void registerUserTokenIndex(Long userId, String newJti, long expirationSeconds) {
        SetOperations<String, String> setOps = stringRedisTemplate.opsForSet();
        if (setOps == null) {
            return;
        }
        String userTokensKey = AuthInterceptor.USER_TOKENS_REDIS_PREFIX + userId;
        Set<String> existingJtis = setOps.members(userTokensKey);
        if (!CollectionUtils.isEmpty(existingJtis)) {
            List<String> expiredJtis = new ArrayList<>();
            for (String oldJti : existingJtis) {
                if (Boolean.FALSE.equals(stringRedisTemplate.hasKey(AuthInterceptor.TOKEN_REDIS_PREFIX + oldJti))) {
                    expiredJtis.add(oldJti);
                }
            }
            if (!expiredJtis.isEmpty()) {
                setOps.remove(userTokensKey, expiredJtis.toArray());
            }
        }
        setOps.add(userTokensKey, newJti);
        stringRedisTemplate.expire(userTokensKey, expirationSeconds, TimeUnit.SECONDS);
    }

    private String resolveCurrentClientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            boolean trustProxy = iaasProperties != null
                    && iaasProperties.getSecurity() != null
                    && iaasProperties.getSecurity().isTrustProxyHeaders();
            return ClientIpResolver.resolve(request, trustProxy);
        }
        return null;
    }

    public UserInfoVO currentUserInfo() {
        UserSession session = UserContextHolder.requireCurrentUser();
        SysUser user = sysUserMapper.selectById(session.getUserId());
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在或会话已失效");
        }
        SysRole role = sysRoleMapper.selectById(user.getRoleId());
        String roleCode = role != null ? role.getRoleCode() : session.getRoleCode();
        String roleName = role != null ? role.getRoleName() : roleCode;
        List<String> permissions = sysPermissionMapper.selectPermCodesByRoleId(user.getRoleId());
        if (permissions == null) {
            permissions = session.getPermissions() != null ? session.getPermissions() : Collections.emptyList();
        }
        QuotaUsageVO quota = quotaService.getQuotaUsage(user.getId(), user.getUsername(), user.getNickname());

        return UserInfoVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .email(user.getEmail())
                .roleCode(roleCode)
                .roleName(roleName)
                .permissions(permissions)
                .quota(quota)
                .build();
    }
}
