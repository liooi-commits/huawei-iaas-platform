package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.EcsService;
import com.biyelunwen.iaas.service.PrivateImageService;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.PrivateImageVO;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PrivateImageController.class, EcsController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase11CPrivateImageMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PrivateImageService privateImageService;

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
    void privateImageEndpointsAndEcsCloneCreateRouteAndEnforceRbac() throws Exception {
        String viewToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String manageToken = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));

        when(privateImageService.listPrivateImages()).thenReturn(List.of(PrivateImageVO.builder()
                .id(11L)
                .name("golden-ubuntu")
                .cloudImageId("mock-img-11")
                .minDiskGb(40)
                .status("ACTIVE")
                .build()));

        mockMvc.perform(get("/api/v1/images/private")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].cloudImageId").value("mock-img-11"));

        mockMvc.perform(post("/api/v1/images/private")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ecsId\":10,\"name\":\"golden-ubuntu\"}"))
                .andExpect(status().isForbidden());

        when(privateImageService.createPrivateImage(any())).thenReturn(PrivateImageVO.builder()
                .id(12L)
                .name("golden-ubuntu")
                .cloudImageId("mock-img-12")
                .minDiskGb(60)
                .status("ACTIVE")
                .build());

        mockMvc.perform(post("/api/v1/images/private")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ecsId\":10,\"name\":\"golden-ubuntu\",\"description\":\"ready\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.minDiskGb").value(60));

        mockMvc.perform(delete("/api/v1/images/private/12")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken))
                .andExpect(status().isOk());
        verify(privateImageService).deletePrivateImage(12L);

        // EcsCreateRequest validation: neither imageId nor privateImageId -> 400
        mockMvc.perform(post("/api/v1/ecs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instanceName\":\"no-image-ecs\",\"flavorId\":\"s6.small.1\"}"))
                .andExpect(status().isBadRequest());

        // Clone-create with privateImageId only -> passes validation & routes
        when(ecsService.createInstance(any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-clone-mvc")
                .instanceId(99L)
                .status("PENDING")
                .build());

        mockMvc.perform(post("/api/v1/ecs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manageToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instanceName\":\"clone-ecs\",\"flavorId\":\"s6.small.1\",\"privateImageId\":12,\"systemDiskGb\":60,\"adminPassword\":\"Clone@2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-clone-mvc"));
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
