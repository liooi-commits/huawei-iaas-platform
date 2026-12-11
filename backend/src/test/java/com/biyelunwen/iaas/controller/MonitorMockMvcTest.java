package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.AlertEvaluationService;
import com.biyelunwen.iaas.service.AlertRecordService;
import com.biyelunwen.iaas.service.AlertRuleService;
import com.biyelunwen.iaas.service.CesMonitorService;
import com.biyelunwen.iaas.vo.AlertEvaluateResultVO;
import com.biyelunwen.iaas.vo.EcsMetricsVO;
import com.biyelunwen.iaas.vo.MockLoadProfileVO;
import com.biyelunwen.iaas.vo.UnreadAlertCountVO;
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

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {MonitorController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class MonitorMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private CesMonitorService cesMonitorService;

    @MockBean
    private AlertRuleService alertRuleService;

    @MockBean
    private AlertEvaluationService alertEvaluationService;

    @MockBean
    private AlertRecordService alertRecordService;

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
    void enforcesAuthPermissionsAndDtoValidationOnMonitorEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/monitor/ecs/1/metrics"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        String noPermToken = registerSession(2L, "viewer", "USER", List.of("ecs:view"));
        mockMvc.perform(get("/api/v1/monitor/ecs/1/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + noPermToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        String monitorToken = registerSession(2L, "student01", "USER", List.of("monitor:manage"));
        when(cesMonitorService.getEcsMetrics(1L, "1h", false))
                .thenReturn(EcsMetricsVO.builder().ecsId(1L).range("1h").metrics(List.of()).build());

        mockMvc.perform(get("/api/v1/monitor/ecs/1/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.range").value("1h"));

        when(alertRecordService.getUnreadCount()).thenReturn(new UnreadAlertCountVO(3L));
        mockMvc.perform(get("/api/v1/monitor/alerts/unread-count")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(3));

        when(alertEvaluationService.evaluateForCurrentUser()).thenReturn(new AlertEvaluateResultVO(2, 1));
        mockMvc.perform(post("/api/v1/monitor/alert-rules/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.evaluatedRules").value(2))
                .andExpect(jsonPath("$.data.triggeredAlerts").value(1));

        String badRuleJson = """
                {
                  "name": "bad-threshold",
                  "ecsId": 1,
                  "metricName": "cpu_util",
                  "comparisonOp": "GT",
                  "threshold": -5
                }
                """;
        mockMvc.perform(post("/api/v1/monitor/alert-rules")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badRuleJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        when(cesMonitorService.getMockLoadProfile(1L))
                .thenReturn(MockLoadProfileVO.builder().ecsId(1L).profile("NORMAL").mockModeEnabled(true).build());
        mockMvc.perform(get("/api/v1/monitor/ecs/1/mock-load")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile").value("NORMAL"));

        when(cesMonitorService.injectMockLoadProfile(1L, "CPU_SPIKE"))
                .thenReturn(MockLoadProfileVO.builder().ecsId(1L).profile("CPU_SPIKE").mockModeEnabled(true).build());
        mockMvc.perform(post("/api/v1/monitor/ecs/1/mock-load")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"profile\":\"CPU_SPIKE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile").value("CPU_SPIKE"));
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
