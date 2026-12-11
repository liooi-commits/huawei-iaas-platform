package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.CloudApiLogService;
import com.biyelunwen.iaas.service.CloudConnectivityService;
import com.biyelunwen.iaas.service.CloudPricingService;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.service.CloudResourceSyncService;
import com.biyelunwen.iaas.service.CostAnalyticsService;
import com.biyelunwen.iaas.service.TopologyService;
import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import com.biyelunwen.iaas.vo.CloudSyncTaskVO;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {SystemController.class, AnalyticsController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase10BControllersMockMvcTest {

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
    private CostAnalyticsService costAnalyticsService;
    @MockBean
    private TopologyService topologyService;
    @MockBean
    private CloudPricingService cloudPricingService;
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
    void accountBalanceAndAsyncCloudSyncEndpointsEnforceAdminRbacAndTriStateContracts() throws Exception {
        String userToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("ecs:view", "ecs:manage"));

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/analytics/account-balance"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/system/cloud-sync/async"))
                .andExpect(status().isUnauthorized());

        // USER -> 403 Forbidden
        mockMvc.perform(get("/api/v1/analytics/account-balance")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(post("/api/v1/system/cloud-sync/async")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // ADMIN -> 200 Account balance AVAILABLE vs MOCK_MODE (strict null amount)
        when(cloudPricingService.getAccountBalance()).thenReturn(CloudAccountBalanceVO.builder()
                .status(CloudAccountBalanceVO.STATUS_AVAILABLE)
                .availableAmount(new BigDecimal("1234.56"))
                .currency("CNY")
                .message("已获取华为云现金账户实时可用余额")
                .fromCache(false)
                .updatedAt(LocalDateTime.now())
                .build());

        mockMvc.perform(get("/api/v1/analytics/account-balance")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.availableAmount").value(1234.56))
                .andExpect(jsonPath("$.data.currency").value("CNY"));

        when(cloudPricingService.getAccountBalance()).thenReturn(CloudAccountBalanceVO.builder()
                .status(CloudAccountBalanceVO.STATUS_MOCK_MODE)
                .availableAmount(null)
                .currency(null)
                .message("Mock 模式")
                .fromCache(false)
                .updatedAt(LocalDateTime.now())
                .build());

        mockMvc.perform(get("/api/v1/analytics/account-balance")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("MOCK_MODE"))
                .andExpect(jsonPath("$.data.availableAmount").value(nullValue()));

        // ADMIN -> async start, poll, and 409 lock conflict
        when(cloudResourceSyncService.startAsyncSync(any()))
                .thenReturn(CloudSyncTaskVO.builder()
                        .taskId("sync-abc123")
                        .status(CloudSyncTaskVO.STATUS_RUNNING)
                        .progressPercent(0)
                        .currentWave(1)
                        .totalWaves(4)
                        .details(List.of())
                        .build())
                .thenThrow(new BusinessException(ErrorCode.CONFLICT, "已有云资源同步任务正在执行（taskId=sync-abc123）"));

        mockMvc.perform(post("/api/v1/system/cloud-sync/async")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("sync-abc123"))
                .andExpect(jsonPath("$.data.status").value("RUNNING"));

        mockMvc.perform(post("/api/v1/system/cloud-sync/async")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));

        when(cloudResourceSyncService.getAsyncSyncTask("sync-abc123"))
                .thenReturn(CloudSyncTaskVO.builder()
                        .taskId("sync-abc123")
                        .status(CloudSyncTaskVO.STATUS_COMPLETED)
                        .progressPercent(100)
                        .currentWave(4)
                        .totalWaves(4)
                        .totalImported(8)
                        .details(List.of())
                        .build());

        mockMvc.perform(get("/api/v1/system/cloud-sync/sync-abc123")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.progressPercent").value(100));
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
