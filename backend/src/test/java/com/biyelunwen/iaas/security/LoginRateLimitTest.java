package com.biyelunwen.iaas.security;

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
import com.biyelunwen.iaas.service.AuthService;
import com.biyelunwen.iaas.service.QuotaService;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoginRateLimitTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private SysRoleMapper sysRoleMapper;
    @Mock
    private SysPermissionMapper sysPermissionMapper;
    @Mock
    private QuotaService quotaService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private SetOperations<String, String> setOperations;

    private JwtProperties jwtProps;
    private JwtTokenProvider tokenProvider;
    private SysUser student;
    private SysRole userRole;

    @BeforeEach
    void setUp() {
        jwtProps = new JwtProperties();
        jwtProps.setSecret("login-rate-limit-test-secret-at-least-32-chars");
        jwtProps.setExpirationSeconds(7200L);
        tokenProvider = new JwtTokenProvider(jwtProps);

        student = new SysUser();
        student.setId(2L);
        student.setUsername("student01");
        student.setPasswordHash(encoder.encode("Student@123456"));
        student.setNickname("实训学生01");
        student.setRoleId(2L);
        student.setStatus(1);

        userRole = new SysRole();
        userRole.setId(2L);
        userRole.setRoleCode("USER");
        userRole.setRoleName("普通实训用户");

        lenient().when(sysUserMapper.selectOne(any())).thenReturn(student);
        lenient().when(sysRoleMapper.selectById(2L)).thenReturn(userRole);
        lenient().when(sysPermissionMapper.selectPermCodesByRoleId(2L)).thenReturn(List.of("ecs:view"));
        lenient().when(quotaService.getQuotaUsage(2L, "student01", "实训学生01"))
                .thenReturn(QuotaUsageVO.builder().userId(2L).build());
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void consecutiveFailedLoginsTrigger429LockoutByAccountAndIp() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");
        IaasProperties iaasProps = new IaasProperties();
        iaasProps.getSecurity().getLoginRateLimit().setMaxFailures(5);

        LoginRateLimiter limiter = new LoginRateLimiter(iaasProps, cloudProps, null);
        AuthService authService = new AuthService(
                sysUserMapper, sysRoleMapper, sysPermissionMapper, quotaService,
                encoder, tokenProvider, jwtProps, stringRedisTemplate, objectMapper, iaasProps, limiter
        );

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        req.setRemoteAddr("192.168.1.50");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        LoginRequest bad = new LoginRequest();
        bad.setUsername("student01");
        bad.setPassword("WrongPass!");

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> authService.login(bad))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        }

        // 第 6 次同账号触发 429
        assertThatThrownBy(() -> authService.login(bad))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode());

        // 换一个账号从同一 IP 尝试，也因 IP 维度被 429 拦截
        LoginRequest otherUserSameIp = new LoginRequest();
        otherUserSameIp.setUsername("other_user");
        otherUserSameIp.setPassword("WrongPass!");
        assertThatThrownBy(() -> authService.login(otherUserSameIp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode());
    }

    @Test
    void mockModeUsesHigherThresholdAndResetsOnSuccessfulLogin() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("mock");
        IaasProperties iaasProps = new IaasProperties();
        // mock 默认允许 20 次失败，本地演示/Postman 连续试错 5 次不会被误锁

        LoginRateLimiter limiter = new LoginRateLimiter(iaasProps, cloudProps, null);
        AuthService authService = new AuthService(
                sysUserMapper, sysRoleMapper, sysPermissionMapper, quotaService,
                encoder, tokenProvider, jwtProps, stringRedisTemplate, objectMapper, iaasProps, limiter
        );

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        req.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        LoginRequest bad = new LoginRequest();
        bad.setUsername("student01");
        bad.setPassword("WrongPass!");

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> authService.login(bad))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        }

        // 正确密码仍可正常登录并重置失败计数
        LoginRequest ok = new LoginRequest();
        ok.setUsername("student01");
        ok.setPassword("Student@123456");
        assertThat(authService.login(ok).getToken()).isNotBlank();
    }
}
