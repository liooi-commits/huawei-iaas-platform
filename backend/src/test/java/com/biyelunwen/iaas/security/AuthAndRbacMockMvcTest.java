package com.biyelunwen.iaas.security;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.controller.AuditLogController;
import com.biyelunwen.iaas.controller.AuthController;
import com.biyelunwen.iaas.controller.HealthController;
import com.biyelunwen.iaas.controller.QuotaController;
import com.biyelunwen.iaas.controller.UserController;
import com.biyelunwen.iaas.service.AuditLogService;
import com.biyelunwen.iaas.service.AuthService;
import com.biyelunwen.iaas.service.QuotaService;
import com.biyelunwen.iaas.service.UserService;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import com.biyelunwen.iaas.vo.UserInfoVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        HealthController.class,
        AuthController.class,
        UserController.class,
        QuotaController.class,
        AuditLogController.class
})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        CloudProperties.class,
        GlobalExceptionHandler.class
})
class AuthAndRbacMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AuthService authService;

    @MockBean
    private UserService userService;

    @MockBean
    private QuotaService quotaService;

    @MockBean
    private AuditLogService auditLogService;

    @MockBean
    private StringRedisTemplate stringRedisTemplate;

    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        valueOperations = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void healthEndpointRemainsPublicWithoutToken() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("UP"));
    }

    @Test
    void unauthenticatedRequestToAuthMeReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void validJwtAbsentFromRedisReturns401() throws Exception {
        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(2L, "student01", "USER");
        when(valueOperations.get(AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti())).thenReturn(null);

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + generated.token()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void validJwtInRedisReturnsCurrentUserInfo() throws Exception {
        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(2L, "student01", "USER");
        UserSession session = UserSession.builder()
                .jti(generated.jti())
                .userId(2L)
                .username("student01")
                .nickname("实训学生01")
                .roleCode("USER")
                .permissions(List.of("ecs:view"))
                .build();
        when(valueOperations.get(AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti()))
                .thenReturn(objectMapper.writeValueAsString(session));
        when(authService.currentUserInfo()).thenReturn(UserInfoVO.builder()
                .id(2L)
                .username("student01")
                .nickname("实训学生01")
                .roleCode("USER")
                .roleName("普通实训用户")
                .build());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + generated.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value("student01"));
    }

    @Test
    void userRoleCallingAdminOnlyUsersEndpointReturns403() throws Exception {
        String token = registerSessionInRedis(2L, "student01", "USER");

        mockMvc.perform(get("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void userRoleCallingAdminOnlyQuotaUpdateReturns403() throws Exception {
        String token = registerSessionInRedis(2L, "student01", "USER");
        String body = """
                {
                  "maxEcsCount": 5,
                  "maxVcpu": 16,
                  "maxMemoryGb": 32,
                  "maxEvsGb": 300,
                  "maxEipCount": 3,
                  "defaultAutoShutdownHour": 2
                }
                """;

        mockMvc.perform(put("/api/v1/quotas/2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void adminRoleCanAccessUsersAndUpdateQuota() throws Exception {
        String token = registerSessionInRedis(1L, "admin", "ADMIN");
        when(userService.listUsers(1, 10, null, null, null)).thenReturn(PageResult.empty(1, 10));
        when(quotaService.updateQuota(eq(2L), any())).thenReturn(QuotaUsageVO.builder()
                .userId(2L)
                .username("student01")
                .maxEcsCount(5)
                .build());

        mockMvc.perform(get("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String body = """
                {
                  "maxEcsCount": 5,
                  "maxVcpu": 16,
                  "maxMemoryGb": 32,
                  "maxEvsGb": 300,
                  "maxEipCount": 3,
                  "defaultAutoShutdownHour": 4
                }
                """;
        mockMvc.perform(put("/api/v1/quotas/2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.maxEcsCount").value(5));
    }

    private String registerSessionInRedis(Long userId, String username, String roleCode) throws Exception {
        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(userId, username, roleCode);
        UserSession session = UserSession.builder()
                .jti(generated.jti())
                .userId(userId)
                .username(username)
                .nickname(username)
                .roleCode(roleCode)
                .permissions(List.of("ecs:view"))
                .build();
        when(valueOperations.get(AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti()))
                .thenReturn(objectMapper.writeValueAsString(session));
        return generated.token();
    }
}
