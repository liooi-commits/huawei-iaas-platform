package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLogAspect;
import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.EvsService;
import com.biyelunwen.iaas.service.ObsService;
import com.biyelunwen.iaas.vo.ObsObjectVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EvsController.class, ObsController.class})
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        GlobalExceptionHandler.class
})
class StorageMockMvcAndAuditTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EvsService evsService;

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
    void invalidBucketNameReturns400AndMissingObsPermReturns403() throws Exception {
        String noObsToken = registerSession(2L, "user", "USER", List.of("ecs:view"));
        String obsToken = registerSession(2L, "student01", "USER", List.of("evs:manage", "obs:manage"));

        mockMvc.perform(get("/api/v1/obs/buckets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + noObsToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        String invalidBucketBody = """
                {
                  "bucketName": "INVALID_BUCKET",
                  "storageClass": "STANDARD",
                  "acl": "PRIVATE"
                }
                """;
        mockMvc.perform(post("/api/v1/obs/buckets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + obsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBucketBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void downloadObjectStreamsBytesWithAttachmentDisposition() throws Exception {
        String obsToken = registerSession(2L, "student01", "USER", List.of("obs:manage"));
        byte[] bytes = "hello-obs".getBytes(StandardCharsets.UTF_8);

        when(obsService.downloadObject(10L, 200L)).thenReturn(
                new ObsService.ObsDownloadPayload("测试文件.txt", "text/plain", bytes.length, new ByteArrayResource(bytes))
        );

        mockMvc.perform(get("/api/v1/obs/buckets/10/objects/200/download")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + obsToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(content().bytes(bytes));
    }

    @Test
    void auditLogAspectSerializesMultipartFileMetadataSafely() {
        SysAuditLogMapper auditMapper = mock(SysAuditLogMapper.class);
        ObsService mockObsService = mock(ObsService.class);
        when(mockObsService.uploadObject(any(), any(), any())).thenReturn(
                ObsObjectVO.builder().id(1L).objectKey("demo.bin").sizeBytes(5L).build()
        );

        ObsController target = new ObsController(mockObsService);
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new AuditLogAspect(auditMapper, new ObjectMapper()));
        ObsController proxy = factory.getProxy();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/obs/buckets/1/objects/upload");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        try {
            MockMultipartFile file = new MockMultipartFile("file", "demo.bin", "application/octet-stream", new byte[]{1, 2, 3, 4, 5});
            proxy.uploadObject(1L, file, "folder/demo.bin");

            ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
            verify(auditMapper).insert(captor.capture());
            assertThat(captor.getValue().getStatus()).isEqualTo("SUCCESS");
            assertThat(captor.getValue().getRequestParams())
                    .contains("\"fileName\":\"demo.bin\"")
                    .contains("\"size\":5")
                    .contains("\"contentType\":\"application/octet-stream\"");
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
