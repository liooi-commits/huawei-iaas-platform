package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.EipService;
import com.biyelunwen.iaas.service.SecurityGroupService;
import com.biyelunwen.iaas.service.VpcNetworkService;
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

@WebMvcTest(controllers = {NetworkController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class NetworkMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private VpcNetworkService vpcNetworkService;

    @MockBean
    private SecurityGroupService securityGroupService;

    @MockBean
    private EipService eipService;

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
    void enforcesAuthAndNetworkPermissionAndDtoValidation() throws Exception {
        mockMvc.perform(get("/api/v1/network/vpcs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        String noPermToken = registerSession(2L, "viewer", "USER", List.of("ecs:view"));
        mockMvc.perform(get("/api/v1/network/vpcs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + noPermToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        String netToken = registerSession(2L, "student01", "USER", List.of("network:manage"));
        when(vpcNetworkService.listVpcs(1, 10, null)).thenReturn(PageResult.empty(1, 10));
        mockMvc.perform(get("/api/v1/network/vpcs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + netToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // Invalid bandwidth (> 300) -> 400
        String badEipBody = """
                {
                  "bandwidthMbps": 500,
                  "chargeMode": "traffic"
                }
                """;
        mockMvc.perform(post("/api/v1/network/eips")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + netToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badEipBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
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
