package com.biyelunwen.iaas.security;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.audit.AuditLogAspect;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.LoginRequest;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.entity.SysRole;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.mapper.SysPermissionMapper;
import com.biyelunwen.iaas.mapper.SysRoleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.service.AuthService;
import com.biyelunwen.iaas.service.QuotaService;
import com.biyelunwen.iaas.vo.LoginVO;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ThreadLocalCleanupAndAuditTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Mock
    private SysAuditLogMapper sysAuditLogMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private SetOperations<String, String> setOperations;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private SysRoleMapper sysRoleMapper;
    @Mock
    private SysPermissionMapper sysPermissionMapper;
    @Mock
    private QuotaService quotaService;

    private JwtTokenProvider jwtTokenProvider;
    private AuthInterceptor authInterceptor;
    private AuthService authService;
    private LoginAuditProxy loginProxy;

    @BeforeEach
    void setUp() {
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret("threadlocal-cleanup-test-secret-at-least-32-chars");
        jwtProperties.setExpirationSeconds(7200L);
        jwtTokenProvider = new JwtTokenProvider(jwtProperties);

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("jwtTokenProvider", jwtTokenProvider);
        bf.addBean("stringRedisTemplate", stringRedisTemplate);
        bf.addBean("objectMapper", objectMapper);

        authInterceptor = new AuthInterceptor(
                bf.getBeanProvider(JwtTokenProvider.class),
                bf.getBeanProvider(StringRedisTemplate.class),
                bf.getBeanProvider(ObjectMapper.class)
        );

        authService = new AuthService(
                sysUserMapper, sysRoleMapper, sysPermissionMapper, quotaService,
                passwordEncoder, jwtTokenProvider, jwtProperties, stringRedisTemplate, objectMapper
        );

        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, objectMapper);
        AspectJProxyFactory factory = new AspectJProxyFactory(new LoginAuditTarget());
        factory.addAspect(aspect);
        loginProxy = factory.getProxy();
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void forbidden403DoesNotPolluteThreadLocalOrSubsequentAuditLog() throws Exception {
        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(2L, "student01", "USER");
        UserSession session = UserSession.builder()
                .jti(generated.jti())
                .userId(2L)
                .username("student01")
                .roleCode("USER")
                .permissions(List.of("ecs:view"))
                .build();
        when(valueOperations.get(AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti()))
                .thenReturn(objectMapper.writeValueAsString(session));

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/users");
        req.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + generated.token());
        MockHttpServletResponse resp = new MockHttpServletResponse();
        HandlerMethod adminHandler = new HandlerMethod(
                new AdminDummyController(),
                AdminDummyController.class.getMethod("adminOnly")
        );

        assertThatThrownBy(() -> authInterceptor.preHandle(req, resp, adminHandler))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        // 403 抛出时 ThreadLocal 必须为空，不能残留 student01
        assertThat(UserContextHolder.get()).isNull();

        // 紧接着同一线程执行登录失败的审计日志，必须记成 hacker 且 userId 为 null
        MockHttpServletRequest loginReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        loginReq.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(loginReq));

        LoginRequest badLogin = new LoginRequest();
        badLogin.setUsername("hacker");
        badLogin.setPassword("wrong");
        assertThatThrownBy(() -> loginProxy.failLogin(badLogin))
                .isInstanceOf(BusinessException.class);

        ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getUserId()).isNull();
        assertThat(captor.getValue().getUsername()).isEqualTo("hacker");
    }

    @Test
    void authServiceLoginCleansUpThreadLocalAfterExecution() {
        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setPasswordHash(passwordEncoder.encode("Admin@123456"));
        admin.setNickname("管理员");
        admin.setRoleId(1L);
        admin.setStatus(1);

        SysRole role = new SysRole();
        role.setId(1L);
        role.setRoleCode("ADMIN");
        role.setRoleName("系统管理员");

        when(sysUserMapper.selectOne(any())).thenReturn(admin);
        when(sysRoleMapper.selectById(1L)).thenReturn(role);
        when(sysPermissionMapper.selectPermCodesByRoleId(1L)).thenReturn(List.of("sys:user:manage"));
        when(quotaService.getQuotaUsage(1L, "admin", "管理员"))
                .thenReturn(QuotaUsageVO.builder().userId(1L).build());

        LoginRequest req = new LoginRequest();
        req.setUsername("admin");
        req.setPassword("Admin@123456");
        authService.login(req);

        assertThat(UserContextHolder.get()).isNull();
    }

    @Test
    void cleanupFilterClearsLeakedThreadLocalOnExceptionAndAuditCapturesSuccessLoginUser() throws Exception {
        UserContextCleanupFilter filter = new UserContextCleanupFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/test");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(req, resp, (r, s) -> {
            UserContextHolder.set(UserSession.builder().userId(99L).username("leaked").roleCode("USER").build());
            throw new RuntimeException("boom");
        })).isInstanceOf(RuntimeException.class);
        assertThat(UserContextHolder.get()).isNull();

        // 成功登录时即使 ThreadLocal 已清理，AuditLogAspect 仍能从 LoginVO 回填操作人
        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setPasswordHash(passwordEncoder.encode("Admin@123456"));
        admin.setNickname("管理员");
        admin.setRoleId(1L);
        admin.setStatus(1);
        SysRole role = new SysRole();
        role.setId(1L);
        role.setRoleCode("ADMIN");
        role.setRoleName("系统管理员");

        when(sysUserMapper.selectOne(any())).thenReturn(admin);
        when(sysRoleMapper.selectById(1L)).thenReturn(role);
        when(sysPermissionMapper.selectPermCodesByRoleId(1L)).thenReturn(List.of("sys:user:manage"));
        when(quotaService.getQuotaUsage(1L, "admin", "管理员"))
                .thenReturn(QuotaUsageVO.builder().userId(1L).build());

        MockHttpServletRequest loginReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        loginReq.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(loginReq));

        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, objectMapper);
        AspectJProxyFactory factory = new AspectJProxyFactory(new RealLoginAuditTarget(authService));
        factory.addAspect(aspect);
        RealLoginAuditProxy proxy = factory.getProxy();

        LoginRequest okLogin = new LoginRequest();
        okLogin.setUsername("admin");
        okLogin.setPassword("Admin@123456");
        proxy.login(okLogin);

        assertThat(UserContextHolder.get()).isNull();
        ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
        assertThat(captor.getValue().getUsername()).isEqualTo("admin");
        assertThat(captor.getValue().getStatus()).isEqualTo("SUCCESS");
    }

    @RestController
    static class AdminDummyController {
        @RequireRoles({"ADMIN"})
        @GetMapping("/api/v1/users")
        public String adminOnly() {
            return "ok";
        }
    }

    interface RealLoginAuditProxy {
        Result<LoginVO> login(LoginRequest request);
    }

    static class RealLoginAuditTarget implements RealLoginAuditProxy {
        private final AuthService delegate;

        RealLoginAuditTarget(AuthService delegate) {
            this.delegate = delegate;
        }

        @Override
        @AuditLog(module = "AUTH", action = "USER_LOGIN")
        public Result<LoginVO> login(LoginRequest request) {
            return Result.ok(delegate.login(request));
        }
    }

    interface LoginAuditProxy {
        void failLogin(LoginRequest request);
    }

    static class LoginAuditTarget implements LoginAuditProxy {
        @Override
        @AuditLog(module = "AUTH", action = "USER_LOGIN")
        public void failLogin(LoginRequest request) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
    }
}
