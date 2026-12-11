package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.CloudApiLogService;
import com.biyelunwen.iaas.service.CloudConnectivityService;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.service.CloudResourceSyncService;
import com.biyelunwen.iaas.vo.CloudApiLogVO;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.CloudRegionStatusVO;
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
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {SystemController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase10AControllersMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private CloudConnectivityService cloudConnectivityService;
    @MockBean
    private CloudResourceSyncService cloudResourceSyncService;
    @MockBean
    private CloudApiLogService cloudApiLogService;
    @MockBean
    private CloudProjectResolver cloudProjectResolver;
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
    void cloudApiLogsEnforcesAdminRoleAndCloudRegionsAllowsAuthenticatedUsers() throws Exception {
        String userToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("ecs:view", "ecs:manage"));

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/system/cloud-api-logs"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/system/cloud-regions"))
                .andExpect(status().isUnauthorized());

        // Non-admin -> 403 on cloud-api-logs
        mockMvc.perform(get("/api/v1/system/cloud-api-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // Admin -> 200 on cloud-api-logs
        when(cloudApiLogService.listLogs(eq(1L), eq(20L), eq("ECS"), eq(false), eq("timeout"), any(), any()))
                .thenReturn(new PageResult<>(
                        List.of(CloudApiLogVO.builder()
                                .id(101L)
                                .serviceName("ECS")
                                .operation("listServersDetails")
                                .region("cn-north-4")
                                .cloudMode("huaweicloud")
                                .success(false)
                                .httpStatus(503)
                                .errorCategory("API_ERROR")
                                .requestId("req-503-01")
                                .retryCount(2)
                                .latencyMs(340L)
                                .triggeredBy("admin")
                                .createdAt(LocalDateTime.now())
                                .build()),
                        1L, 1L, 20L));

        mockMvc.perform(get("/api/v1/system/cloud-api-logs")
                        .param("serviceName", "ECS")
                        .param("success", "false")
                        .param("keyword", "timeout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].serviceName").value("ECS"))
                .andExpect(jsonPath("$.data.records[0].requestId").value("req-503-01"));

        // Authenticated USER & ADMIN -> 200 on cloud-regions
        when(cloudProjectResolver.listAvailableRegions()).thenReturn(List.of(
                CloudRegionStatusVO.builder()
                        .regionId("cn-north-4")
                        .displayName("华北-北京四")
                        .projectId("proj-bj4")
                        .projectName("cn-north-4")
                        .projectSource("IAM_AUTO_DISCOVERED")
                        .active(true)
                        .available(true)
                        .build()
        ));

        mockMvc.perform(get("/api/v1/system/cloud-regions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].regionId").value("cn-north-4"))
                .andExpect(jsonPath("$.data[0].projectSource").value("IAM_AUTO_DISCOVERED"));

        // Upgraded 7-service connectivity payload
        when(cloudConnectivityService.checkConnectivity()).thenReturn(CloudConnectivityVO.builder()
                .cloudMode("mock")
                .region("cn-north-4")
                .overallStatus("UP")
                .discoveredProjectCount(4)
                .matchedProjectId("mock-project-cn-north-4")
                .availableRegions(List.of("cn-north-4", "cn-east-3"))
                .projectIdSource("IAM_AUTO_DISCOVERED")
                .services(List.of())
                .build());

        mockMvc.perform(post("/api/v1/system/cloud-connectivity")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.projectIdSource").value("IAM_AUTO_DISCOVERED"))
                .andExpect(jsonPath("$.data.discoveredProjectCount").value(4));
    }

    private String registerSession(Long userId, String username, String roleCode, List<String> perms) throws Exception {
        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(userId, username, roleCode);
        UserSession session = UserSession.builder()
                .jti(generated.jti())
                .userId(userId)
                .username(username)
                .nickname(username)
                .roleCode(roleCode)
                .permissions(perms)
                .build();
        when(valueOperations.get(AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti()))
                .thenReturn(objectMapper.writeValueAsString(session));
        return generated.token();
    }
}
