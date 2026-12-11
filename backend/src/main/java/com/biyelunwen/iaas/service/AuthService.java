package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.dto.LoginRequest;
import com.biyelunwen.iaas.entity.SysRole;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.SysPermissionMapper;
import com.biyelunwen.iaas.mapper.SysRoleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.LoginVO;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import com.biyelunwen.iaas.vo.UserInfoVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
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

    public LoginVO login(LoginRequest request) {
        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, request.getUsername().trim())
        );
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "账号已被禁用，请联系管理员");
        }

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
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "会话序列化失败");
        }

        UserContextHolder.set(session);
        QuotaUsageVO quota = quotaService.getQuotaUsage(user.getId(), user.getUsername(), user.getNickname());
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
        }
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
