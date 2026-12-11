package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.GovernanceService;
import com.biyelunwen.iaas.vo.FinOpsWasteScanVO;
import com.biyelunwen.iaas.vo.SecurityComplianceVO;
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

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = GovernanceController.class)
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase12AGovernanceMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private GovernanceService governanceService;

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
    void governanceEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/governance/security-check"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/governance/waste-scan"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userAndAdminCanQuerySecurityCheckAndWasteScan() throws Exception {
        String userToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("ecs:view", "ecs:manage"));

        when(governanceService.securityCheck(any())).thenReturn(SecurityComplianceVO.builder()
                .score(85)
                .grade("GOOD")
                .checkedAt("2026-11-30T20:00:00Z")
                .scannedResourceCount(4)
                .totalRuleCount(5)
                .passedRuleCount(4)
                .highRiskCount(1)
                .mediumRiskCount(0)
                .lowRiskCount(0)
                .ruleSummaries(List.of())
                .findings(List.of())
                .build());

        when(governanceService.wasteScan(any(), anyInt(), anyInt())).thenReturn(FinOpsWasteScanVO.builder()
                .scannedAt("2026-11-30T20:00:00Z")
                .idleDays(7)
                .snapshotIdleDays(30)
                .totalWasteCount(1)
                .totalMonthlyWaste(new BigDecimal("72.00"))
                .totalAnnualWaste(new BigDecimal("864.00"))
                .currency("CNY")
                .pricingSource("LOCAL_REFERENCE")
                .pricingSourceLabel("本地参考价估算")
                .categorySummaries(List.of())
                .items(List.of())
                .build());

        mockMvc.perform(get("/api/v1/governance/security-check")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.score").value(85))
                .andExpect(jsonPath("$.data.grade").value("GOOD"))
                .andExpect(jsonPath("$.data.totalRuleCount").value(5));

        mockMvc.perform(get("/api/v1/governance/waste-scan")
                        .param("userId", "2")
                        .param("idleDays", "14")
                        .param("snapshotIdleDays", "45")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalMonthlyWaste").value(72.00))
                .andExpect(jsonPath("$.data.totalAnnualWaste").value(864.00))
                .andExpect(jsonPath("$.data.currency").value("CNY"));

        verify(governanceService).securityCheck(null);
        verify(governanceService).wasteScan(2L, 14, 45);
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
