package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLogAspect;
import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.dto.EcsChangeOsRequest;
import com.biyelunwen.iaas.dto.EcsReinstallOsRequest;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.EcsService;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorOptionVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorsVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EcsController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase11AEcsMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EcsService ecsService;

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
    void resizeFlavorsAndLifecycleEndpointsEnforceRbacAndRouteCorrectly() throws Exception {
        String viewToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String manageToken = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));

        when(ecsService.getResizeFlavors(10L)).thenReturn(EcsResizeFlavorsVO.builder()
                .ecsId(10L)
                .currentFlavorId("s6.small.1")
                .currentHourlyPrice(new BigDecimal("0.0800"))
                .pricingSource("HUAWEICLOUD_BSS")
                .flavors(List.of(EcsResizeFlavorOptionVO.builder()
                        .flavorId("s6.large.2")
                        .vcpu(2)
                        .memoryGb(4)
                        .hourlyDiff(new BigDecimal("0.2000"))
                        .quotaAllowed(true)
                        .build()))
                .build());

        mockMvc.perform(get("/api/v1/ecs/10/resize-flavors")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentFlavorId").value("s6.small.1"))
                .andExpect(jsonPath("$.data.flavors[0].hourlyDiff").value(0.2));

        // ecs:view-only user cannot invoke resize / reboot / reinstall-os / change-os
        mockMvc.perform(post("/api/v1/ecs/10/resize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetFlavorId\":\"s6.large.2\"}"))
                .andExpect(status().isForbidden());

        when(ecsService.resizeInstance(eq(10L), any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-res-1").instanceId(10L).status("PENDING").build());
        mockMvc.perform(post("/api/v1/ecs/10/resize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetFlavorId\":\"s6.large.2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-res-1"));

        when(ecsService.rebootInstance(eq(10L), any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-reb-1").instanceId(10L).status("PENDING").build());
        // Reboot with no body (default SOFT) and explicit HARD
        mockMvc.perform(post("/api/v1/ecs/10/reboot")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-reb-1"));
        mockMvc.perform(post("/api/v1/ecs/10/reboot")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"HARD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-reb-1"));

        when(ecsService.reinstallOs(eq(10L), any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-reinst-1").instanceId(10L).status("PENDING").build());
        mockMvc.perform(post("/api/v1/ecs/10/reinstall-os")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"authType\":\"PASSWORD\",\"adminPassword\":\"Strong@2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-reinst-1"));

        when(ecsService.changeOs(eq(10L), any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-change-1").instanceId(10L).status("PENDING").build());
        mockMvc.perform(post("/api/v1/ecs/10/change-os")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageId\":\"openeuler-22.03-lts\",\"authType\":\"PASSWORD\",\"adminPassword\":\"Strong@2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-change-1"));
    }

    @Test
    void auditLogMasksAdminPasswordInReinstallAndChangeOsRequests() {
        SysAuditLogMapper auditMapper = mock(SysAuditLogMapper.class);
        EcsService mockService = mock(EcsService.class);
        EcsController target = new EcsController(mockService);

        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new AuditLogAspect(auditMapper, new ObjectMapper()));
        EcsController proxy = factory.getProxy();

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/ecs/10/reinstall-os");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        try {
            EcsReinstallOsRequest reinstall = new EcsReinstallOsRequest();
            reinstall.setAuthType("PASSWORD");
            reinstall.setAdminPassword("SuperSecretOs@2026");
            proxy.reinstallOs(10L, reinstall);

            EcsChangeOsRequest changeOs = new EcsChangeOsRequest();
            changeOs.setImageId("openeuler-22.03-lts");
            changeOs.setAuthType("PASSWORD");
            changeOs.setAdminPassword("AnotherSecretOs@2026");
            proxy.changeOs(10L, changeOs);

            ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
            verify(auditMapper, times(2)).insert(captor.capture());

            List<SysAuditLog> logs = captor.getAllValues();
            assertThat(logs.get(0).getAction()).isEqualTo("REINSTALL_ECS_OS");
            assertThat(logs.get(0).getRequestParams())
                    .contains("\"adminPassword\":\"***\"")
                    .doesNotContain("SuperSecretOs@2026");

            assertThat(logs.get(1).getAction()).isEqualTo("CHANGE_ECS_OS");
            assertThat(logs.get(1).getRequestParams())
                    .contains("\"adminPassword\":\"***\"")
                    .doesNotContain("AnotherSecretOs@2026");
        } finally {
            UserContextHolder.clear();
            RequestContextHolder.resetRequestAttributes();
        }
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
