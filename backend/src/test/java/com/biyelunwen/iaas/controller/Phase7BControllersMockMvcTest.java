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
import com.biyelunwen.iaas.service.EipService;
import com.biyelunwen.iaas.service.ObsService;
import com.biyelunwen.iaas.service.SecurityGroupService;
import com.biyelunwen.iaas.service.VpcNetworkService;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.EcsBatchActionResultVO;
import com.biyelunwen.iaas.vo.EcsOverviewVO;
import com.biyelunwen.iaas.vo.EcsSyncStatusVO;
import com.biyelunwen.iaas.vo.ObsPresignVO;
import com.biyelunwen.iaas.vo.SecurityGroupRuleTemplateVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        NetworkController.class,
        EcsController.class,
        TaskController.class,
        SystemController.class,
        ObsController.class,
        ObsPublicController.class
})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class Phase7BControllersMockMvcTest {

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
    private EcsService ecsService;
    @MockBean
    private AsyncTaskService asyncTaskService;
    @MockBean
    private CloudConnectivityService cloudConnectivityService;
    @MockBean
    private CloudResourceSyncService cloudResourceSyncService;
    @MockBean
    private ObsService obsService;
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
    void ruleTemplatesTagsBatchOverviewSyncEndpointsWork() throws Exception {
        String token = registerSession(2L, "student01", "USER", List.of("ecs:view", "ecs:manage", "network:manage"));

        when(securityGroupService.listRuleTemplates()).thenReturn(List.of(
                SecurityGroupRuleTemplateVO.builder().id("ssh").name("SSH").portRange("22").highRiskIfOpenAll(true).build()
        ));
        mockMvc.perform(get("/api/v1/network/security-groups/rule-templates")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("ssh"));

        when(ecsService.batchAction(any())).thenReturn(EcsBatchActionResultVO.builder()
                .action("STOP").total(1).succeededCount(1).failedCount(0).build());
        mockMvc.perform(post("/api/v1/ecs/batch-action")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ecsIds\":[1],\"action\":\"STOP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.succeededCount").value(1));

        when(ecsService.getOverview(1L)).thenReturn(EcsOverviewVO.builder().build());
        mockMvc.perform(get("/api/v1/ecs/1/overview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        when(ecsService.syncInstanceStatus(1L)).thenReturn(EcsSyncStatusVO.builder()
                .ecsId(1L).drifted(true).previousStatus("RUNNING").currentStatus("STOPPED").build());
        mockMvc.perform(post("/api/v1/ecs/1/sync-status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.drifted").value(true));

        mockMvc.perform(put("/api/v1/ecs/1/tags")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tags\":{\"env\":\"prod\"}}"))
                .andExpect(status().isOk());
    }

    @Test
    void cloudConnectivityAdminOnlyAndObsPublicPresignedWorksWithoutAuth() throws Exception {
        String userToken = registerSession(2L, "student01", "USER", List.of("ecs:view", "obs:manage"));
        String adminToken = registerSession(1L, "admin", "ADMIN", List.of("ecs:view"));

        mockMvc.perform(post("/api/v1/system/cloud-connectivity")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        when(cloudConnectivityService.checkConnectivity()).thenReturn(CloudConnectivityVO.builder()
                .cloudMode("mock").overallStatus("UP").akConfigured(false).skConfigured(false).build());
        mockMvc.perform(post("/api/v1/system/cloud-connectivity")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.overallStatus").value("UP"));

        when(obsService.presignDownload(eq(1L), eq(2L), eq(900))).thenReturn(ObsPresignVO.builder()
                .bucketId(1L).objectId(2L).url("/api/v1/obs/public/presigned?bucketId=1&objectId=2&expires=9999999999&signature=sig")
                .expireSeconds(900).build());
        mockMvc.perform(post("/api/v1/obs/buckets/1/objects/2/presign")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expireSeconds").value(900));

        byte[] data = "public-bytes".getBytes(StandardCharsets.UTF_8);
        when(obsService.downloadPublicPresigned(1L, 2L, 9999999999L, "sig"))
                .thenReturn(new ObsService.ObsDownloadPayload("demo.txt", "text/plain", data.length, new ByteArrayResource(data)));

        // Unauthenticated public presigned download bypasses AuthInterceptor
        mockMvc.perform(get("/api/v1/obs/public/presigned")
                        .param("bucketId", "1")
                        .param("objectId", "2")
                        .param("expires", "9999999999")
                        .param("signature", "sig"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(data));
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
