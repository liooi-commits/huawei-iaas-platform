package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.ObsPresignProperties;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudObsObject;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudObsObjectMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.SecurityGroupRiskUtils;
import com.biyelunwen.iaas.vo.ObsPresignVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SecurityGroupRiskAndObsPresignTest {

    @TempDir
    Path tempDir;

    @Mock
    private CloudObsBucketMapper cloudObsBucketMapper;
    @Mock
    private CloudObsObjectMapper cloudObsObjectMapper;
    @Mock
    private SysUserMapper sysUserMapper;

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void securityGroupRiskEvaluationFlagsHighMediumLowAccurately() {
        CloudSecurityGroupRule sshOpen = rule("INGRESS", "allow", "TCP", "22", "0.0.0.0/0");
        assertThat(SecurityGroupRiskUtils.evaluateRule(sshOpen).riskLevel()).isEqualTo("HIGH");

        CloudSecurityGroupRule mysqlOpen = rule("INGRESS", "allow", "TCP", "3306", "0.0.0.0/0");
        assertThat(SecurityGroupRiskUtils.evaluateRule(mysqlOpen).riskLevel()).isEqualTo("HIGH");

        CloudSecurityGroupRule allOpen = rule("INGRESS", "allow", "ANY", "ALL", "0.0.0.0/0");
        assertThat(SecurityGroupRiskUtils.evaluateRule(allOpen).riskLevel()).isEqualTo("HIGH");

        CloudSecurityGroupRule httpOpen = rule("INGRESS", "allow", "TCP", "80", "0.0.0.0/0");
        assertThat(SecurityGroupRiskUtils.evaluateRule(httpOpen).riskLevel()).isEqualTo("LOW");

        CloudSecurityGroupRule httpsOpen = rule("INGRESS", "allow", "TCP", "443", "0.0.0.0/0");
        assertThat(SecurityGroupRiskUtils.evaluateRule(httpsOpen).riskLevel()).isEqualTo("LOW");

        CloudSecurityGroupRule sshScoped = rule("INGRESS", "allow", "TCP", "22", "10.0.0.0/8");
        assertThat(SecurityGroupRiskUtils.evaluateRule(sshScoped).riskLevel()).isEqualTo("LOW");

        CloudSecurityGroupRule customPortOpen = rule("INGRESS", "allow", "TCP", "8080", "0.0.0.0/0");
        assertThat(SecurityGroupRiskUtils.evaluateRule(customPortOpen).riskLevel()).isEqualTo("MEDIUM");

        assertThat(SecurityGroupRiskUtils.RULE_TEMPLATES)
                .anyMatch(t -> "ssh".equals(t.getId()) && t.isHighRiskIfOpenAll())
                .anyMatch(t -> "http".equals(t.getId()) && !t.isHighRiskIfOpenAll());
    }

    @Test
    void obsPresignUrlDownloadsValidAndRejectsTamperedOrExpired() throws Exception {
        CloudProperties props = new CloudProperties();
        props.getMock().setObsStorageDir(tempDir.toString());
        ObsPresignProperties obsPresignProps = new ObsPresignProperties();
        obsPresignProps.setSecret("test-obs-presign-secret-independent-key-2026");

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("obsPresignProperties", obsPresignProps);
        MockCloudObsClient obsClient = new MockCloudObsClient(props, bf.getBeanProvider(ObsPresignProperties.class));
        ObsService obsService = new ObsService(cloudObsBucketMapper, cloudObsObjectMapper, sysUserMapper, obsClient, props);

        obsClient.createBucket("lab-share", "cn-north-4", "STANDARD", "PRIVATE");
        byte[] content = "hello-obs-presigned-payload".getBytes(StandardCharsets.UTF_8);
        obsClient.uploadObject("lab-share", "docs/notes.txt", new ByteArrayInputStream(content), content.length, "text/plain");

        CloudObsBucket bucket = new CloudObsBucket();
        bucket.setId(10L);
        bucket.setUserId(2L);
        bucket.setBucketName("lab-share");
        when(cloudObsBucketMapper.selectById(10L)).thenReturn(bucket);

        CloudObsObject obj = new CloudObsObject();
        obj.setId(20L);
        obj.setBucketId(10L);
        obj.setUserId(2L);
        obj.setObjectKey("docs/notes.txt");
        obj.setContentType("text/plain");
        obj.setSizeBytes((long) content.length);
        when(cloudObsObjectMapper.selectById(20L)).thenReturn(obj);

        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        ObsPresignVO presigned = obsService.presignDownload(10L, 20L, 600);
        UserContextHolder.clear();

        assertThat(presigned.getUrl()).contains("/api/v1/obs/public/presigned?bucketId=10&objectId=20");
        long expires = extractQueryLong(presigned.getUrl(), "expires");
        String signature = extractQueryString(presigned.getUrl(), "signature");

        // Unauthenticated valid download succeeds byte-for-byte
        ObsService.ObsDownloadPayload payload = obsService.downloadPublicPresigned(10L, 20L, expires, signature);
        try (var in = payload.resource().getInputStream()) {
            assertThat(in.readAllBytes()).isEqualTo(content);
        }

        // Tampered signature -> 403
        assertThatThrownBy(() -> obsService.downloadPublicPresigned(10L, 20L, expires, signature + "tamper"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // Expired timestamp -> 403
        long expiredTs = Instant.now().getEpochSecond() - 60;
        assertThatThrownBy(() -> obsService.downloadPublicPresigned(10L, 20L, expiredTs, signature))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    private CloudSecurityGroupRule rule(String direction, String action, String protocol, String portRange, String cidr) {
        CloudSecurityGroupRule r = new CloudSecurityGroupRule();
        r.setDirection(direction);
        r.setAction(action);
        r.setProtocol(protocol);
        r.setPortRange(portRange);
        r.setRemoteIpPrefix(cidr);
        return r;
    }

    private long extractQueryLong(String url, String key) {
        return Long.parseLong(extractQueryString(url, key));
    }

    private String extractQueryString(String url, String key) {
        String query = url.substring(url.indexOf('?') + 1);
        for (String param : query.split("&")) {
            String[] kv = param.split("=", 2);
            if (kv.length == 2 && kv[0].equals(key)) {
                return kv[1];
            }
        }
        throw new IllegalArgumentException("Missing query key: " + key);
    }
}
