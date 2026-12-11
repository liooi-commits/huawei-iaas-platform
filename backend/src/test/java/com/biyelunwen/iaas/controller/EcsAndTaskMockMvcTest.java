package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLogAspect;
import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.dto.EcsResetPasswordRequest;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.AsyncTaskService;
import com.biyelunwen.iaas.service.EcsService;
import com.biyelunwen.iaas.vo.AsyncTaskVO;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EcsSpecVO;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EcsController.class, TaskController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class EcsAndTaskMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EcsService ecsService;

    @MockBean
    private AsyncTaskService asyncTaskService;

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
    void unauthenticatedListEcsReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/ecs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void userWithoutEcsManagePermissionGets403AndWithPermissionGets200() throws Exception {
        String viewOnlyToken = registerSession(2L, "viewer", "USER", List.of("ecs:view"));
        String manageToken = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));

        String createJson = """
                {
                  "instanceName": "ecs-demo",
                  "flavorId": "s6.small.1",
                  "vcpu": 1,
                  "memoryGb": 1,
                  "imageId": "ubuntu-22.04-server-amd64",
                  "adminPassword": "Password@123"
                }
                """;

        mockMvc.perform(post("/api/v1/ecs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewOnlyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        when(ecsService.createInstance(any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-001")
                .instanceId(1L)
                .status("PENDING")
                .build());

        mockMvc.perform(post("/api/v1/ecs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.taskId").value("task-001"));
    }

    @Test
    void getTaskReturnsTaskStatus() throws Exception {
        String token = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        when(asyncTaskService.getTask("task-001")).thenReturn(AsyncTaskVO.builder()
                .taskId("task-001")
                .userId(2L)
                .status("RUNNING")
                .progress(40)
                .build());

        mockMvc.perform(get("/api/v1/tasks/task-001")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RUNNING"))
                .andExpect(jsonPath("$.data.progress").value(40));
    }

    @Test
    void resetPasswordAuditMasksNewPassword() {
        SysAuditLogMapper auditMapper = mock(SysAuditLogMapper.class);
        EcsService mockService = mock(EcsService.class);
        EcsController target = new EcsController(mockService);

        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new AuditLogAspect(auditMapper, new ObjectMapper()));
        EcsController proxy = factory.getProxy();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ecs/1/reset-password");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        try {
            EcsResetPasswordRequest req = new EcsResetPasswordRequest();
            req.setNewPassword("TopSecret@2026");
            proxy.resetPassword(1L, req);

            ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
            verify(auditMapper).insert(captor.capture());
            assertThat(captor.getValue().getAction()).isEqualTo("RESET_ECS_PASSWORD");
            assertThat(captor.getValue().getRequestParams())
                    .contains("\"newPassword\":\"***\"")
                    .doesNotContain("TopSecret@2026");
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

    @Test
    void specsAndRenewLeaseEndpointsRouteCorrectly() throws Exception {
        String token = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));
        when(ecsService.getSpecs(true)).thenReturn(EcsSpecVO.builder()
                .cloudMode("mock")
                .region("cn-north-4")
                .customOptions(EcsSpecVO.CustomOptions.builder()
                        .leasePresets(List.of(2, 6, 12, 24, 72, 168))
                        .maxLeaseHoursForUser(168)
                        .maxLeaseHoursForAdmin(720)
                        .defaultLeaseAction("STOP")
                        .build())
                .build());

        mockMvc.perform(get("/api/v1/ecs/specs?forceRefresh=true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customOptions.leasePresets[0]").value(2))
                .andExpect(jsonPath("$.data.customOptions.maxLeaseHoursForUser").value(168));

        when(ecsService.renewLease(org.mockito.ArgumentMatchers.eq(10L), any())).thenReturn(EcsInstanceVO.builder()
                .id(10L)
                .leaseAction("STOP")
                .build());

        mockMvc.perform(post("/api/v1/ecs/10/lease/renew")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extendHours\": 12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(10));
    }
}
