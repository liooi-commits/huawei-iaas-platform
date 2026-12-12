package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.common.BusinessException;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String ADMIN_SEED_HASH = "$2a$10$46X5cmKKdzA3qTXHTQrc1uAMsOavsU7rRM.FAh9j1zJoXpUHGjBtO";
    private static final String STUDENT_SEED_HASH = "$2a$10$Vytds2IqV3KMqRthlJpf5u3vnTrpbLLBuvYCCj245dX4jjAmAfjuK";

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

    private BCryptPasswordEncoder passwordEncoder;
    private JwtProperties jwtProperties;
    private JwtTokenProvider jwtTokenProvider;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        jwtProperties = new JwtProperties();
        jwtProperties.setSecret("unit-test-secret-key-at-least-32-characters-long");
        jwtProperties.setExpirationSeconds(7200L);
        jwtTokenProvider = new JwtTokenProvider(jwtProperties);
        authService = new AuthService(
                sysUserMapper,
                sysRoleMapper,
                sysPermissionMapper,
                quotaService,
                passwordEncoder,
                jwtTokenProvider,
                jwtProperties,
                stringRedisTemplate,
                new ObjectMapper()
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void seedHashesInSchemaSqlMatchDocumentedDemoPasswords() throws Exception {
        assertThat(passwordEncoder.matches("Admin@123456", ADMIN_SEED_HASH)).isTrue();
        assertThat(passwordEncoder.matches("Student@123456", STUDENT_SEED_HASH)).isTrue();

        Path schemaPath = Path.of("..", "sql", "schema.sql");
        if (Files.exists(schemaPath)) {
            String sql = Files.readString(schemaPath);
            assertThat(sql).contains(ADMIN_SEED_HASH).contains(STUDENT_SEED_HASH);
        }
    }

    @Test
    void loginSuccessReturnsJwtAndWritesRedisSession() {
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setPasswordHash(ADMIN_SEED_HASH);
        user.setNickname("平台管理员");
        user.setRoleId(1L);
        user.setStatus(1);

        SysRole role = new SysRole();
        role.setId(1L);
        role.setRoleCode("ADMIN");
        role.setRoleName("系统管理员");

        when(sysUserMapper.selectOne(any())).thenReturn(user);
        when(sysRoleMapper.selectById(1L)).thenReturn(role);
        when(sysPermissionMapper.selectPermCodesByRoleId(1L)).thenReturn(List.of("sys:user:manage"));
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
        when(quotaService.getQuotaUsage(1L, "admin", "平台管理员"))
                .thenReturn(QuotaUsageVO.builder().userId(1L).maxEcsCount(20).build());

        LoginRequest req = new LoginRequest();
        req.setUsername("admin");
        req.setPassword("Admin@123456");

        LoginVO result = authService.login(req);

        assertThat(result.getToken()).isNotBlank();
        assertThat(result.getExpiresIn()).isEqualTo(7200L);
        assertThat(result.getUserInfo().getRoleCode()).isEqualTo("ADMIN");

        Claims claims = jwtTokenProvider.parseToken(result.getToken());
        verify(valueOperations).set(
                eq(AuthInterceptor.TOKEN_REDIS_PREFIX + claims.getId()),
                any(String.class),
                eq(7200L),
                eq(TimeUnit.SECONDS)
        );
        verify(setOperations).add(AuthInterceptor.USER_TOKENS_REDIS_PREFIX + "1", claims.getId());
        verify(stringRedisTemplate).expire(AuthInterceptor.USER_TOKENS_REDIS_PREFIX + "1", 7200L, TimeUnit.SECONDS);
    }

    @Test
    void loginWithInvalidPasswordThrows401() {
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setPasswordHash(ADMIN_SEED_HASH);
        user.setStatus(1);

        when(sysUserMapper.selectOne(any())).thenReturn(user);

        LoginRequest req = new LoginRequest();
        req.setUsername("admin");
        req.setPassword("WrongPassword!");

        assertThatThrownBy(() -> authService.login(req))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(401);
    }

    @Test
    void logoutDeletesRedisSessionKey() {
        when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
        UserContextHolder.set(UserSession.builder()
                .jti("jti-123")
                .userId(1L)
                .username("admin")
                .roleCode("ADMIN")
                .build());

        authService.logout();

        verify(stringRedisTemplate).delete(AuthInterceptor.TOKEN_REDIS_PREFIX + "jti-123");
        verify(setOperations).remove(AuthInterceptor.USER_TOKENS_REDIS_PREFIX + "1", "jti-123");
    }
}
