package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.AsyncTaskService;
import com.biyelunwen.iaas.service.CloudConnectivityService;
import com.biyelunwen.iaas.service.CloudResourceSyncService;
import com.biyelunwen.iaas.service.EcsService;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.CloudResourceSyncVO;
import com.biyelunwen.iaas.vo.EcsRemoteConsoleVO;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EcsController.class, SystemController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase8BControllersMockMvcTest {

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
    private CloudConnectivityService cloudConnectivityService;
    @MockBean
    private CloudResourceSyncService cloudResourceSyncService;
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
    void remoteConsoleAndCloudSyncEndpointsEnforcePermissionsAndReturnPayloads() throws Exception {
        String userViewOnly = registerSession(2L, "viewer", "USER", List.of("ecs:view"));
        String userManage = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("ecs:view", "ecs:manage"));

        mockMvc.perform(post("/api/v1/ecs/10/remote-console")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userViewOnly))
                .andExpect(status().isForbidden());

        when(ecsService.getRemoteConsole(10L)).thenReturn(EcsRemoteConsoleVO.builder()
                .ecsId(10L)
                .instanceName("web-01")
                .url("mock://novnc-console/mock-ecs-10")
                .protocol("vnc")
                .type("novnc")
                .build());
        mockMvc.perform(post("/api/v1/ecs/10/remote-console")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userManage))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value("novnc"))
                .andExpect(jsonPath("$.data.url").value("mock://novnc-console/mock-ecs-10"));

        mockMvc.perform(post("/api/v1/system/cloud-sync")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userManage)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        when(cloudResourceSyncService.syncCloudResources(any())).thenReturn(CloudResourceSyncVO.builder()
                .cloudMode("mock")
                .totalDiscovered(8)
                .totalImported(8)
                .totalSkipped(0)
                .totalFailed(0)
                .build());
        mockMvc.perform(post("/api/v1/system/cloud-sync")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalImported").value(8));

        when(cloudConnectivityService.checkConnectivity()).thenReturn(CloudConnectivityVO.builder()
                .cloudMode("mock")
                .overallStatus("UP")
                .services(List.of())
                .build());
        mockMvc.perform(post("/api/v1/system/cloud-connectivity")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.overallStatus").value("UP"));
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
