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
import com.biyelunwen.iaas.service.EvsService;
import com.biyelunwen.iaas.service.EvsSnapshotPolicyService;
import com.biyelunwen.iaas.service.ExportService;
import com.biyelunwen.iaas.vo.AlertRecordVO;
import com.biyelunwen.iaas.vo.EvsSnapshotPolicyVO;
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
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EvsController.class, MonitorController.class, ExportController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase13AMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EvsService evsService;
    @MockBean
    private EvsSnapshotPolicyService evsSnapshotPolicyService;
    @MockBean
    private CesMonitorService cesMonitorService;
    @MockBean
    private AlertRuleService alertRuleService;
    @MockBean
    private AlertEvaluationService alertEvaluationService;
    @MockBean
    private AlertRecordService alertRecordService;
    @MockBean
    private ExportService exportService;
    @MockBean
    private StringRedisTemplate stringRedisTemplate;

    private ValueOperations<String, String> valueOperations;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        valueOperations = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void snapshotPoliciesAndAlertHandleRoutesWork() throws Exception {
        String userToken = registerSession(2L, "student01", "USER",
                List.of("evs:manage", "monitor:manage"));

        when(evsSnapshotPolicyService.listPolicies()).thenReturn(List.of(EvsSnapshotPolicyVO.builder()
                .id(1L)
                .volumeId(10L)
                .policyName("nightly")
                .frequency("DAILY")
                .runHour(2)
                .maxRetainCount(7)
                .enabled(true)
                .build()));
        when(evsSnapshotPolicyService.upsertPolicy(eq(10L), any())).thenReturn(EvsSnapshotPolicyVO.builder()
                .id(1L)
                .volumeId(10L)
                .policyName("nightly")
                .build());
        when(evsSnapshotPolicyService.runPolicyNow(1L)).thenReturn(EvsSnapshotPolicyVO.builder()
                .id(1L)
                .lastRunStatus("SUCCESS")
                .build());

        mockMvc.perform(get("/api/v1/evs/snapshot-policies")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].policyName").value("nightly"));

        mockMvc.perform(post("/api/v1/evs/10/snapshot-policy")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"policyName\":\"nightly\",\"frequency\":\"DAILY\",\"runHour\":2,\"maxRetainCount\":7,\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1));

        mockMvc.perform(post("/api/v1/evs/snapshot-policies/1/run-now")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastRunStatus").value("SUCCESS"));

        mockMvc.perform(delete("/api/v1/evs/snapshot-policies/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk());

        when(alertRecordService.handleAlert(eq(5L), any())).thenReturn(AlertRecordVO.builder()
                .id(5L)
                .handleStatus("RESOLVED")
                .handledBy("student01")
                .handleNote("已处理")
                .build());

        mockMvc.perform(put("/api/v1/monitor/alerts/5/handle")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handleStatus\":\"RESOLVED\",\"handleNote\":\"已处理\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.handleStatus").value("RESOLVED"))
                .andExpect(jsonPath("$.data.handledBy").value("student01"));
    }

    @Test
    void exportEndpointsEnforceRbacAndReturnUtf8BomCsv() throws Exception {
        mockMvc.perform(get("/api/v1/export/resources").param("type", "ecs"))
                .andExpect(status().isUnauthorized());

        String userToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("ecs:view", "sys:audit:view"));

        byte[] sampleCsv = "\uFEFFID,名称\r\n1,web\r\n".getBytes(StandardCharsets.UTF_8);
        when(exportService.exportResourcesCsv("ecs")).thenReturn(sampleCsv);
        when(exportService.exportAuditLogsCsv("ECS", null)).thenReturn(sampleCsv);
        when(exportService.exportCloudApiLogsCsv("EVS", true)).thenReturn(sampleCsv);

        MvcResult res = mockMvc.perform(get("/api/v1/export/resources")
                        .param("type", "ecs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8"))
                .andReturn();
        byte[] body = res.getResponse().getContentAsByteArray();
        assertEquals((byte) 0xEF, body[0]);
        assertEquals((byte) 0xBB, body[1]);
        assertEquals((byte) 0xBF, body[2]);

        mockMvc.perform(get("/api/v1/export/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/export/cloud-api-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/export/audit-logs")
                        .param("module", "ECS")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8"));

        mockMvc.perform(get("/api/v1/export/cloud-api-logs")
                        .param("serviceName", "EVS")
                        .param("success", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8"));

        verify(exportService).exportAuditLogsCsv("ECS", null);
        verify(exportService).exportCloudApiLogsCsv("EVS", true);
    }

    private String registerSession(Long userId, String username, String roleCode, List<String> permissions) throws Exception {
        JwtTokenProvider.GeneratedToken generated = jwtTokenProvider.generateToken(userId, username, roleCode);
        UserSession session = UserSession.builder()
                .jti(generated.jti())
                .userId(userId)
                .username(username)
                .nickname(username)
                .roleCode(roleCode)
                .permissions(permissions)
                .build();
        when(valueOperations.get(AuthInterceptor.TOKEN_REDIS_PREFIX + generated.jti()))
                .thenReturn(objectMapper.writeValueAsString(session));
        return generated.token();
    }
}
