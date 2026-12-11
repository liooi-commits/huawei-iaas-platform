package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.CostAnalyticsService;
import com.biyelunwen.iaas.service.QuotaRequestService;
import com.biyelunwen.iaas.service.TopologyService;
import com.biyelunwen.iaas.vo.CostEstimateVO;
import com.biyelunwen.iaas.vo.CostOverviewVO;
import com.biyelunwen.iaas.vo.QuotaRequestVO;
import com.biyelunwen.iaas.vo.TopologyGraphVO;
import com.biyelunwen.iaas.vo.TopologySummaryVO;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AnalyticsController.class, QuotaRequestController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class AnalyticsAndQuotaRequestMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private CostAnalyticsService costAnalyticsService;

    @MockBean
    private TopologyService topologyService;

    @MockBean
    private QuotaRequestService quotaRequestService;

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
    void enforcesAuthAdminOnlyApprovalAndDtoValidationAcrossAnalyticsAndQuotaRequests() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/topology"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        String studentToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("sys:quota:manage"));

        // USER calling approve/reject -> 403
        mockMvc.perform(put("/api/v1/quota-requests/1/approve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(put("/api/v1/quota-requests/1/reject")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewComment\":\"deny\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // ADMIN approve -> 200
        when(quotaRequestService.approveRequest(eq(1L), any()))
                .thenReturn(QuotaRequestVO.builder().id(1L).status("APPROVED").build());
        mockMvc.perform(put("/api/v1/quota-requests/1/approve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewComment\":\"OK\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        // Blank reason -> 400
        mockMvc.perform(post("/api/v1/quota-requests")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestedMaxEcsCount\":5,\"requestedMaxVcpu\":16,\"requestedMaxMemoryGb\":32,\"requestedMaxEvsGb\":200,\"requestedMaxEipCount\":3,\"reason\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // Analytics endpoints -> 200
        when(costAnalyticsService.estimateCost(any()))
                .thenReturn(CostEstimateVO.builder()
                        .resolvedFlavor("s6.small.1")
                        .hourlyCost(0.12)
                        .pricingSource("LOCAL_REFERENCE")
                        .pricingSourceLabel("本地参考价估算")
                        .pricingNote("当前处于 Mock 沙箱模式，按华为云公开按需参考单价估算")
                        .fallbackReason(null)
                        .build());
        mockMvc.perform(post("/api/v1/analytics/cost-estimate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vcpu\":1,\"memoryGb\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resolvedFlavor").value("s6.small.1"))
                .andExpect(jsonPath("$.data.pricingSource").value("LOCAL_REFERENCE"))
                .andExpect(jsonPath("$.data.pricingSourceLabel").value("本地参考价估算"));

        when(costAnalyticsService.getCostOverview())
                .thenReturn(CostOverviewVO.builder()
                        .currentHourlyCost(0.50)
                        .totalSavedCost(2.40)
                        .pricingSource("HUAWEICLOUD_BSS")
                        .pricingSourceLabel("华为云 BSS 实时询价")
                        .pricingNote("已对接华为云费用中心按需实时询价（按小时计费，实际账单以控制台为准）")
                        .build());
        mockMvc.perform(get("/api/v1/analytics/cost-overview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSavedCost").value(2.40))
                .andExpect(jsonPath("$.data.pricingSource").value("HUAWEICLOUD_BSS"))
                .andExpect(jsonPath("$.data.pricingSourceLabel").value("华为云 BSS 实时询价"));

        when(topologyService.getTopology())
                .thenReturn(TopologyGraphVO.builder()
                        .nodes(List.of())
                        .links(List.of())
                        .summary(TopologySummaryVO.builder().ecsCount(1).build())
                        .build());
        mockMvc.perform(get("/api/v1/analytics/topology")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.ecsCount").value(1));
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
