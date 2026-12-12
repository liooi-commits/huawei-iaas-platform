package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.WebMvcConfig;
import com.biyelunwen.iaas.controller.ObsPublicController;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudObsObject;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudObsObjectMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.ObsPresignVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ObsPublicController.class)
@Import({
        WebMvcConfig.class,
        AuthInterceptor.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        ObsService.class,
        MockCloudObsClient.class,
        GlobalExceptionHandler.class,
        ObsPresignSecurityMockMvcTest.TestStorageConfig.class
})
class ObsPresignSecurityMockMvcTest {

    private static final String OLD_PUBLIC_DEFAULT_JWT_SECRET =
            "replace-with-at-least-32-chars-random-secret-key-2026";

    @TempDir
    static Path tempDir;

    @TestConfiguration
    static class TestStorageConfig {
        @Bean
        CloudProperties cloudProperties() {
            CloudProperties props = new CloudProperties();
            props.setMode("mock");
            props.getMock().setObsStorageDir(tempDir.toString());
            return props;
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MockCloudObsClient mockCloudObsClient;

    @Autowired
    private ObsService obsService;

    @MockBean
    private CloudObsBucketMapper cloudObsBucketMapper;

    @MockBean
    private CloudObsObjectMapper cloudObsObjectMapper;

    @MockBean
    private SysUserMapper sysUserMapper;

    @MockBean
    private StringRedisTemplate stringRedisTemplate;

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void forgedPresignUsingOldDefaultJwtSecretMustReturn403WhileValidReturns200AndTamperedReturns403()
            throws Exception {
        mockCloudObsClient.createBucket("sec-bucket", "cn-north-4", "STANDARD", "PRIVATE");
        byte[] content = "confidential-obs-content".getBytes(StandardCharsets.UTF_8);
        mockCloudObsClient.uploadObject(
                "sec-bucket",
                "docs/secret.txt",
                new ByteArrayInputStream(content),
                content.length,
                "text/plain"
        );

        CloudObsBucket bucket = new CloudObsBucket();
        bucket.setId(101L);
        bucket.setUserId(2L);
        bucket.setBucketName("sec-bucket");
        when(cloudObsBucketMapper.selectById(101L)).thenReturn(bucket);

        CloudObsObject obj = new CloudObsObject();
        obj.setId(202L);
        obj.setBucketId(101L);
        obj.setUserId(2L);
        obj.setObjectKey("docs/secret.txt");
        obj.setContentType("text/plain");
        obj.setSizeBytes((long) content.length);
        when(cloudObsObjectMapper.selectById(202L)).thenReturn(obj);

        // 1. 使用仓库旧公开默认 JWT 密钥伪造预签名 -> 必须 403
        long futureExpires = Instant.now().getEpochSecond() + 600;
        String forgedSig = hmacSha256Hex(
                OLD_PUBLIC_DEFAULT_JWT_SECRET,
                "obs-presign:101:202:" + futureExpires
        );

        mockMvc.perform(get("/api/v1/obs/public/presigned")
                        .param("bucketId", "101")
                        .param("objectId", "202")
                        .param("expires", String.valueOf(futureExpires))
                        .param("signature", forgedSig))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 2. 正常生成的预签名 -> 200 且内容一致
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        ObsPresignVO presigned = obsService.presignDownload(101L, 202L, 600);
        UserContextHolder.clear();

        String validExpires = extractQueryParam(presigned.getUrl(), "expires");
        String validSig = extractQueryParam(presigned.getUrl(), "signature");

        mockMvc.perform(get("/api/v1/obs/public/presigned")
                        .param("bucketId", "101")
                        .param("objectId", "202")
                        .param("expires", validExpires)
                        .param("signature", validSig))
                .andExpect(status().isOk())
                .andExpect(content().bytes(content));

        // 3. 篡改签名 -> 403
        String tamperedSig = validSig.substring(0, validSig.length() - 2) + "ff";
        if (tamperedSig.equals(validSig)) {
            tamperedSig = validSig.substring(0, validSig.length() - 2) + "00";
        }
        mockMvc.perform(get("/api/v1/obs/public/presigned")
                        .param("bucketId", "101")
                        .param("objectId", "202")
                        .param("expires", validExpires)
                        .param("signature", tamperedSig))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    private static String hmacSha256Hex(String secret, String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static String extractQueryParam(String url, String key) {
        String query = url.substring(url.indexOf('?') + 1);
        for (String param : query.split("&")) {
            String[] kv = param.split("=", 2);
            if (kv.length == 2 && kv[0].equals(key)) {
                return kv[1];
            }
        }
        throw new IllegalArgumentException("Missing query param: " + key);
    }
}
