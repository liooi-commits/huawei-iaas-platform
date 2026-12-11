package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.EvsService;
import com.biyelunwen.iaas.vo.EvsResizeResponseVO;
import com.biyelunwen.iaas.vo.EvsSnapshotVO;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EvsController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase11BEvsMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EvsService evsService;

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
    void evsResizeAndSnapshotEndpointsEnforceRbacValidationAndRouteCorrectly() throws Exception {
        String noEvsToken = registerSession(2L, "student01", "USER", List.of("ecs:view"));
        String evsToken = registerSession(2L, "student01", "USER", List.of("evs:manage"));

        mockMvc.perform(get("/api/v1/evs/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + noEvsToken))
                .andExpect(status().isForbidden());

        // Validation error (< 10 GB)
        mockMvc.perform(post("/api/v1/evs/10/resize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + evsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newSizeGb\": 5}"))
                .andExpect(status().isBadRequest());

        when(evsService.resizeVolume(eq(10L), any())).thenReturn(EvsResizeResponseVO.builder()
                .volumeId(10L)
                .volumeName("vol-data")
                .previousSizeGb(40)
                .newSizeGb(80)
                .status("IN_USE")
                .onlineExpanded(true)
                .osResizeHint("growpart /dev/vdb 1")
                .build());

        mockMvc.perform(post("/api/v1/evs/10/resize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + evsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newSizeGb\": 80}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.newSizeGb").value(80))
                .andExpect(jsonPath("$.data.onlineExpanded").value(true));

        when(evsService.createSnapshot(eq(10L), any())).thenReturn(EvsSnapshotVO.builder()
                .id(501L)
                .volumeId(10L)
                .name("snap-01")
                .sizeGb(80)
                .status("AVAILABLE")
                .build());

        mockMvc.perform(post("/api/v1/evs/10/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + evsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"snap-01\", \"description\": \"manual backup\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(501));

        when(evsService.listSnapshots(10L)).thenReturn(List.of(EvsSnapshotVO.builder()
                .id(501L)
                .volumeId(10L)
                .volumeName("vol-data")
                .name("snap-01")
                .status("AVAILABLE")
                .build()));

        mockMvc.perform(get("/api/v1/evs/snapshots?volumeId=10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + evsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].volumeName").value("vol-data"));

        when(evsService.rollbackSnapshot(501L)).thenReturn(EvsSnapshotVO.builder()
                .id(501L)
                .status("AVAILABLE")
                .volumeStatus("AVAILABLE")
                .build());

        mockMvc.perform(post("/api/v1/evs/snapshots/501/rollback")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + evsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(501));

        mockMvc.perform(delete("/api/v1/evs/snapshots/501")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + evsToken))
                .andExpect(status().isOk());
        verify(evsService).deleteSnapshot(501L);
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
