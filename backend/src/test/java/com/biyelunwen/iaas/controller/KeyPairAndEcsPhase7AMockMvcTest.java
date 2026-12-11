package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.AsyncTaskService;
import com.biyelunwen.iaas.service.EcsService;
import com.biyelunwen.iaas.service.KeyPairService;
import com.biyelunwen.iaas.vo.EcsConnectGuideVO;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.KeyPairCreateVO;
import com.biyelunwen.iaas.vo.KeyPairVO;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {KeyPairController.class, EcsController.class, TaskController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class KeyPairAndEcsPhase7AMockMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private KeyPairService keyPairService;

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
    void keypairCrudAndCreateEcsWithKeypairEndpointWorks() throws Exception {
        String token = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));

        when(keyPairService.createKeyPair(any())).thenReturn(KeyPairCreateVO.builder()
                .id(1L)
                .name("lab-rsa")
                .algorithm("RSA")
                .fingerprint("SHA256:abc")
                .downloadFilename("lab-rsa.pem")
                .privateKeyPem("-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----\n")
                .build());

        mockMvc.perform(post("/api/v1/keypairs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"lab-rsa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.downloadFilename").value("lab-rsa.pem"));

        when(keyPairService.listKeyPairs(null)).thenReturn(List.of(KeyPairVO.builder()
                .id(1L)
                .name("lab-rsa")
                .boundEcsCount(1)
                .build()));

        mockMvc.perform(get("/api/v1/keypairs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].boundEcsCount").value(1));

        // Create ECS using KEYPAIR without adminPassword
        when(ecsService.createInstance(any())).thenReturn(EcsCreateResponseVO.builder()
                .taskId("task-kp-1")
                .instanceId(10L)
                .status("PENDING")
                .build());

        mockMvc.perform(post("/api/v1/ecs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "instanceName": "kp-ecs-01",
                                  "flavorId": "s6.small.1",
                                  "imageId": "ubuntu-22.04-server-amd64",
                                  "authType": "KEYPAIR",
                                  "keypairId": 1,
                                  "autoCreateDefaultNetwork": true,
                                  "allocateEip": true,
                                  "deletionProtection": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-kp-1"));
    }

    @Test
    void deletionProtectionAndConnectGuideEndpointsWork() throws Exception {
        String token = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage"));

        when(ecsService.updateDeletionProtection(eq(10L), any())).thenReturn(EcsInstanceVO.builder()
                .id(10L)
                .deletionProtection(false)
                .build());

        mockMvc.perform(put("/api/v1/ecs/10/deletion-protection")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deletionProtection").value(false));

        when(ecsService.getConnectGuide(10L)).thenReturn(EcsConnectGuideVO.builder()
                .ecsId(10L)
                .ready(true)
                .sshCommand("chmod 400 lab-rsa.pem && ssh -i lab-rsa.pem root@121.36.1.2")
                .checks(List.of(EcsConnectGuideVO.CheckItem.builder()
                        .code("INSTANCE_RUNNING")
                        .passed(true)
                        .build()))
                .build());

        mockMvc.perform(get("/api/v1/ecs/10/connect-guide")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ready").value(true))
                .andExpect(jsonPath("$.data.sshCommand").value("chmod 400 lab-rsa.pem && ssh -i lab-rsa.pem root@121.36.1.2"));

        mockMvc.perform(delete("/api/v1/keypairs/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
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
