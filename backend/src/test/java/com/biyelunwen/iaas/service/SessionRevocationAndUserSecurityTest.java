package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.controller.AuthController;
import com.biyelunwen.iaas.controller.UserController;
import com.biyelunwen.iaas.dto.LoginRequest;
import com.biyelunwen.iaas.dto.ResetPasswordRequest;
import com.biyelunwen.iaas.dto.UserUpdateRequest;
import com.biyelunwen.iaas.entity.SysRole;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.SysPermissionMapper;
import com.biyelunwen.iaas.mapper.SysRoleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SessionRevocationAndUserSecurityTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private SysRoleMapper sysRoleMapper;
    @Mock
    private SysPermissionMapper sysPermissionMapper;
    @Mock
    private QuotaService quotaService;

    private Map<String, String> valueStore;
    private Map<String, Set<String>> setStore;
    private Map<String, Long> keyTtlSeconds;
    private StringRedisTemplate redisTemplate;

    private JwtTokenProvider jwtTokenProvider;
    private AuthService authService;
    private UserService userService;
    private MockMvc mockMvc;

    private SysRole adminRole;
    private SysRole userRole;
    private SysUser admin1;
    private SysUser admin2;
    private SysUser student;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        valueStore = new ConcurrentHashMap<>();
        setStore = new ConcurrentHashMap<>();
        keyTtlSeconds = new ConcurrentHashMap<>();

        redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);

        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOps);

        lenient().doAnswer(inv -> {
            String key = inv.getArgument(0);
            String val = inv.getArgument(1);
            long timeout = inv.getArgument(2);
            valueStore.put(key, val);
            keyTtlSeconds.put(key, timeout);
            return null;
        }).when(valueOps).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));

        lenient().when(valueOps.get(anyString())).thenAnswer(inv -> valueStore.get(inv.<String>getArgument(0)));

        lenient().when(setOps.add(anyString(), any())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            Object[] vals = inv.getArguments();
            Set<String> set = setStore.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
            long added = 0;
            for (int i = 1; i < vals.length; i++) {
                if (vals[i] instanceof String s && set.add(s)) {
                    added++;
                } else if (vals[i] instanceof String[] arr) {
                    for (String s : arr) {
                        if (set.add(s)) added++;
                    }
                }
            }
            return added;
        });

        lenient().when(setOps.members(anyString())).thenAnswer(inv -> {
            Set<String> s = setStore.get(inv.<String>getArgument(0));
            return s == null ? Set.of() : Set.copyOf(s);
        });

        lenient().when(setOps.remove(anyString(), any())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            Set<String> set = setStore.get(key);
            if (set == null) return 0L;
            long removed = 0;
            Object[] args = inv.getArguments();
            for (int i = 1; i < args.length; i++) {
                if (args[i] instanceof Object[] arr) {
                    for (Object o : arr) {
                        if (set.remove(o)) removed++;
                    }
                } else if (set.remove(args[i])) {
                    removed++;
                }
            }
            return removed;
        });

        lenient().when(redisTemplate.hasKey(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            return valueStore.containsKey(key) || setStore.containsKey(key);
        });

        lenient().when(redisTemplate.expire(anyString(), anyLong(), any(TimeUnit.class))).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long timeout = inv.getArgument(1);
            if (valueStore.containsKey(key) || setStore.containsKey(key)) {
                keyTtlSeconds.put(key, timeout);
                return true;
            }
            return false;
        });

        lenient().when(redisTemplate.delete(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            boolean removed = valueStore.remove(key) != null | setStore.remove(key) != null;
            keyTtlSeconds.remove(key);
            return removed;
        });

        lenient().when(redisTemplate.delete(any(Collection.class))).thenAnswer(inv -> {
            Collection<String> keys = inv.getArgument(0);
            long count = 0;
            for (String k : keys) {
                boolean removed = valueStore.remove(k) != null | setStore.remove(k) != null;
                keyTtlSeconds.remove(k);
                if (removed) count++;
            }
            return count;
        });

        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret("session-revocation-test-secret-at-least-32-bytes-long");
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
                redisTemplate,
                objectMapper
        );
        userService = new UserService(sysUserMapper, sysRoleMapper, quotaService, passwordEncoder, authService);

        AuthInterceptor authInterceptor = new AuthInterceptor(
                new org.springframework.beans.factory.support.StaticListableBeanFactory() {{
                    addBean("jwtTokenProvider", jwtTokenProvider);
                    addBean("stringRedisTemplate", redisTemplate);
                    addBean("objectMapper", objectMapper);
                }}.getBeanProvider(JwtTokenProvider.class),
                new org.springframework.beans.factory.support.StaticListableBeanFactory() {{
                    addBean("stringRedisTemplate", redisTemplate);
                }}.getBeanProvider(StringRedisTemplate.class),
                new org.springframework.beans.factory.support.StaticListableBeanFactory() {{
                    addBean("objectMapper", objectMapper);
                }}.getBeanProvider(ObjectMapper.class)
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(new AuthController(authService), new UserController(userService))
                .addMappedInterceptors(
                        new String[]{"/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/users", "/api/v1/users/**"},
                        authInterceptor
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        adminRole = new SysRole();
        adminRole.setId(1L);
        adminRole.setRoleCode("ADMIN");
        adminRole.setRoleName("系统管理员");

        userRole = new SysRole();
        userRole.setId(2L);
        userRole.setRoleCode("USER");
        userRole.setRoleName("普通实训用户");

        admin1 = new SysUser();
        admin1.setId(1L);
        admin1.setUsername("admin");
        admin1.setPasswordHash(passwordEncoder.encode("Admin@123456"));
        admin1.setNickname("主管理员");
        admin1.setRoleId(1L);
        admin1.setStatus(1);

        admin2 = new SysUser();
        admin2.setId(3L);
        admin2.setUsername("admin2");
        admin2.setPasswordHash(passwordEncoder.encode("Admin2@123456"));
        admin2.setNickname("副管理员");
        admin2.setRoleId(1L);
        admin2.setStatus(1);

        student = new SysUser();
        student.setId(2L);
        student.setUsername("student01");
        student.setPasswordHash(passwordEncoder.encode("Student@123456"));
        student.setNickname("实训学生01");
        student.setRoleId(2L);
        student.setStatus(1);

        lenient().when(sysRoleMapper.selectById(1L)).thenReturn(adminRole);
        lenient().when(sysRoleMapper.selectById(2L)).thenReturn(userRole);
        lenient().when(sysPermissionMapper.selectPermCodesByRoleId(1L)).thenReturn(List.of("sys:user:manage"));
        lenient().when(sysPermissionMapper.selectPermCodesByRoleId(2L)).thenReturn(List.of("ecs:view"));
        lenient().when(quotaService.getQuotaUsage(anyLong(), anyString(), anyString()))
                .thenReturn(QuotaUsageVO.builder().userId(2L).maxEcsCount(3).build());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void disableUserRevokesAllOldTokensImmediatelyWith401() throws Exception {
        when(sysUserMapper.selectOne(any())).thenReturn(admin1, student);
        lenient().when(sysUserMapper.selectById(2L)).thenReturn(student);

        String adminToken = loginAndGetToken("admin", "Admin@123456");
        String studentToken = loginAndGetToken("student01", "Student@123456");

        String userTokensKey = "iaas:auth:user_tokens:2";
        assertThat(setStore.get(userTokensKey)).isNotNull().isNotEmpty();
        assertThat(keyTtlSeconds.get(userTokensKey)).isEqualTo(7200L);

        // 禁用前可正常访问
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken))
                .andExpect(status().isOk());

        // 管理员禁用 student01
        UserUpdateRequest disableReq = new UserUpdateRequest();
        disableReq.setNickname("实训学生01");
        disableReq.setRoleId(2L);
        disableReq.setStatus(0);

        mockMvc.perform(put("/api/v1/users/2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(disableReq)))
                .andExpect(status().isOk());

        // 禁用后旧 token 访问任意受保护接口必须立即 401
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void demoteAdminRevokesOldTokenAndNewLoginHasUpdatedRole() throws Exception {
        when(sysUserMapper.selectOne(any())).thenReturn(admin1, admin2, admin2);
        lenient().when(sysUserMapper.selectById(3L)).thenReturn(admin2);
        when(sysUserMapper.selectCount(any(Wrapper.class))).thenReturn(2L);

        String admin1Token = loginAndGetToken("admin", "Admin@123456");
        String admin2OldToken = loginAndGetToken("admin2", "Admin2@123456");

        // 管理员把 admin2 降级为 USER
        UserUpdateRequest demoteReq = new UserUpdateRequest();
        demoteReq.setNickname("副管理员");
        demoteReq.setRoleId(2L);
        demoteReq.setStatus(1);

        mockMvc.perform(put("/api/v1/users/3")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(demoteReq)))
                .andExpect(status().isOk());

        // 降级后旧 token 访问管理员接口立即 401
        mockMvc.perform(get("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin2OldToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 重新登录不受影响，且新 token 访问管理员接口返回 403
        String admin2NewToken = loginAndGetToken("admin2", "Admin2@123456");
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin2NewToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roleCode").value("USER"));

        mockMvc.perform(get("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin2NewToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void resetPasswordRevokesOldTokenAndNewPasswordLoginWorks() throws Exception {
        when(sysUserMapper.selectOne(any())).thenReturn(admin1, student, student);
        when(sysUserMapper.selectById(2L)).thenReturn(student);

        String adminToken = loginAndGetToken("admin", "Admin@123456");
        String studentOldToken = loginAndGetToken("student01", "Student@123456");

        ResetPasswordRequest resetReq = new ResetPasswordRequest();
        resetReq.setNewPassword("NewPass@2026");

        mockMvc.perform(put("/api/v1/users/2/reset-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetReq)))
                .andExpect(status().isOk());

        // 重置密码后旧 token 立即 401
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentOldToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 新密码登录不受影响
        String studentNewToken = loginAndGetToken("student01", "NewPass@2026");
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentNewToken))
                .andExpect(status().isOk());
    }

    @Test
    void lastAdminCannotDemoteSelfOrDisableSelf() throws Exception {
        when(sysUserMapper.selectOne(any())).thenReturn(admin1);
        when(sysUserMapper.selectById(1L)).thenReturn(admin1);
        when(sysUserMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        String adminToken = loginAndGetToken("admin", "Admin@123456");

        // 最后一个 ADMIN 尝试把自己降级 -> 400 + 明确中文错误
        UserUpdateRequest demoteSelf = new UserUpdateRequest();
        demoteSelf.setNickname("主管理员");
        demoteSelf.setRoleId(2L);
        demoteSelf.setStatus(1);

        mockMvc.perform(put("/api/v1/users/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(demoteSelf)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("管理员")));

        // 禁止禁用自己逻辑保留
        UserUpdateRequest disableSelf = new UserUpdateRequest();
        disableSelf.setNickname("主管理员");
        disableSelf.setRoleId(1L);
        disableSelf.setStatus(0);

        mockMvc.perform(put("/api/v1/users/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(disableSelf)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("不能禁用当前正在登录的管理员账号"));
    }

    private String loginAndGetToken(String username, String password) throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername(username);
        req.setPassword(password);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("token").asText();
    }
}
