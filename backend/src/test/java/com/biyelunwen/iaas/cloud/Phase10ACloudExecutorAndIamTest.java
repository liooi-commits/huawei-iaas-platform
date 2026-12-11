package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.cloud.CloudIamClient.CloudProjectInfo;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudApiLog;
import com.biyelunwen.iaas.mapper.CloudApiLogMapper;
import com.biyelunwen.iaas.service.CloudApiLogService;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.service.CloudProjectResolver.ProjectResolution;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.huaweicloud.sdk.core.exception.ConnectionException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.core.http.HttpConfig;
import com.huaweicloud.sdk.iam.v3.IamClient;
import com.huaweicloud.sdk.iam.v3.model.KeystoneListProjectsRequest;
import com.huaweicloud.sdk.iam.v3.model.KeystoneListProjectsResponse;
import com.huaweicloud.sdk.iam.v3.model.ProjectResult;
import com.obs.services.ObsConfiguration;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Phase10ACloudExecutorAndIamTest {

    @Test
    void huaweiCloudIamClientFiltersDomainAndDisabledProjectsAndLogsSuccess() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");
        cloudProps.getHuaweicloud().setAk("TEST_AK_UNIT_0001");
        cloudProps.getHuaweicloud().setSk("TEST_SK_UNIT_0001");
        cloudProps.getHuaweicloud().setRegion("cn-north-4");

        IaasProperties iaasProps = new IaasProperties();
        CloudApiLogMapper logMapper = mock(CloudApiLogMapper.class);
        CloudApiLogService logService = new CloudApiLogService(logMapper, iaasProps, cloudProps);
        CloudCallExecutor executor = new CloudCallExecutor(cloudProps, iaasProps, logService);

        IamClient iamSdk = mock(IamClient.class);
        KeystoneListProjectsResponse resp = new KeystoneListProjectsResponse()
                .withProjects(List.of(
                        new ProjectResult().withId("proj-bj4").withName("cn-north-4").withDomainId("dom-1").withEnabled(true).withIsDomain(false),
                        new ProjectResult().withId("proj-sh1").withName("cn-east-3").withDomainId("dom-1").withEnabled(true).withIsDomain(false),
                        new ProjectResult().withId("proj-off").withName("cn-south-1").withDomainId("dom-1").withEnabled(false).withIsDomain(false),
                        new ProjectResult().withId("dom-root").withName("default_domain").withDomainId("dom-1").withEnabled(true).withIsDomain(true)
                ));
        when(iamSdk.keystoneListProjects(any(KeystoneListProjectsRequest.class))).thenReturn(resp);

        HuaweiCloudIamClient client = new HuaweiCloudIamClient(cloudProps, iamSdk, executor);
        List<CloudProjectInfo> projects = client.listProjects();

        assertThat(projects).hasSize(2);
        assertThat(projects).extracting(CloudProjectInfo::name).containsExactly("cn-north-4", "cn-east-3");
        assertThat(client.probeConnectivity()).contains("2");

        ArgumentCaptor<CloudApiLog> logCaptor = ArgumentCaptor.forClass(CloudApiLog.class);
        verify(logMapper, times(2)).insert(logCaptor.capture());
        assertThat(logCaptor.getAllValues().get(0).getServiceName()).isEqualTo("IAM");
        assertThat(logCaptor.getAllValues().get(0).getSuccess()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void cloudProjectResolverEnforcesPrecedenceCachesInRedisAndHandlesEviction() throws Exception {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");
        cloudProps.getHuaweicloud().setAk("TEST_AK_UNIT_0001");
        cloudProps.getHuaweicloud().setSk("TEST_SK_UNIT_0001");
        cloudProps.getHuaweicloud().setRegion("cn-east-3");
        cloudProps.getHuaweicloud().setProjectId("");

        IaasProperties iaasProps = new IaasProperties();
        CloudIamClient iamClient = mock(CloudIamClient.class);
        when(iamClient.listProjects()).thenReturn(List.of(
                new CloudProjectInfo("proj-bj4-auto", "cn-north-4", "dom-1", true),
                new CloudProjectInfo("proj-sh1-auto", "cn-east-3", "dom-1", true)
        ));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        ObjectMapper om = new ObjectMapper();
        String expectedJson = om.writeValueAsString(iamClient.listProjects());
        when(valueOps.get(CloudProjectResolver.IAM_PROJECTS_KEY_PREFIX + "huaweicloud"))
                .thenReturn(null)
                .thenReturn(expectedJson);

        CloudProjectResolver resolver = new CloudProjectResolver(cloudProps, iaasProps, iamClient, redis, om);

        // Blank projectId -> auto-discovers cn-east-3 and writes to Redis cache with 600s TTL
        ProjectResolution first = resolver.resolveForRegion(null);
        assertThat(first.projectId()).isEqualTo("proj-sh1-auto");
        assertThat(first.source()).isEqualTo(CloudProjectResolver.SOURCE_IAM_AUTO_DISCOVERED);
        assertThat(first.discoveredProjectCount()).isEqualTo(2);
        verify(valueOps).set(eq(CloudProjectResolver.IAM_PROJECTS_KEY_PREFIX + "huaweicloud"),
                anyString(), eq(600L), eq(TimeUnit.SECONDS));

        // Second call -> served from Redis without extra IAM SDK call (note constructor test called listProjects once above)
        ProjectResolution second = resolver.resolveForRegion("cn-north-4");
        assertThat(second.projectId()).isEqualTo("proj-bj4-auto");
        verify(iamClient, times(2)).listProjects();

        // Explicit HUAWEICLOUD_PROJECT_ID takes precedence for default region
        cloudProps.getHuaweicloud().setProjectId("explicit-project-999");
        ProjectResolution explicit = resolver.resolveForRegion(null);
        assertThat(explicit.projectId()).isEqualTo("explicit-project-999");
        assertThat(explicit.source()).isEqualTo(CloudProjectResolver.SOURCE_CONFIGURED);

        resolver.evictProjectsCache();
        verify(redis).delete(CloudProjectResolver.IAM_PROJECTS_KEY_PREFIX + "huaweicloud");
    }

    @Test
    void cloudCallExecutorRetriesOnlyReadOnlyTransientErrorsAndSanitizesLogs() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");
        cloudProps.getHuaweicloud().setAk("TEST_AK_MASK_0001");
        cloudProps.getHuaweicloud().setSk("TEST_SK_MASK_0001");
        cloudProps.getHuaweicloud().setRegion("cn-north-4");

        IaasProperties iaasProps = new IaasProperties();
        iaasProps.getCloudHttp().setMaxRetries(2);
        iaasProps.getCloudHttp().setRetryBaseDelayMs(1L);

        CloudApiLogMapper logMapper = mock(CloudApiLogMapper.class);
        CloudApiLogService logService = new CloudApiLogService(logMapper, iaasProps, cloudProps);
        CloudCallExecutor executor = new CloudCallExecutor(cloudProps, iaasProps, logService);

        // 1. Read-only transient 503 -> retries twice and succeeds on 3rd attempt
        AtomicInteger readAttempts = new AtomicInteger(0);
        ServiceResponseException sre503 = mock(ServiceResponseException.class);
        when(sre503.getHttpStatusCode()).thenReturn(503);
        when(sre503.getErrorCode()).thenReturn("APIGW.0503");
        when(sre503.getErrorMsg()).thenReturn("Backend temporarily unavailable");

        String ok = executor.execute("ECS", "listServersDetails", true, () -> {
            if (readAttempts.incrementAndGet() < 3) {
                throw sre503;
            }
            return "recovered";
        });
        assertThat(ok).isEqualTo("recovered");
        assertThat(readAttempts.get()).isEqualTo(3);

        // 2. Read-only 401 -> no retry, logs sanitized error + requestId
        AtomicInteger authAttempts = new AtomicInteger(0);
        ServiceResponseException sre401 = mock(ServiceResponseException.class);
        when(sre401.getHttpStatusCode()).thenReturn(401);
        when(sre401.getErrorCode()).thenReturn("APIGW.0301");
        when(sre401.getErrorMsg()).thenReturn("Invalid AK=TEST_AK_MASK_0001 sk=TEST_SK_MASK_0001");
        when(sre401.getRequestId()).thenReturn("req-401-trace-001");

        assertThatThrownBy(() -> executor.execute("ECS", "novaListZones", true, () -> {
            authAttempts.incrementAndGet();
            throw sre401;
        })).isSameAs(sre401);
        assertThat(authAttempts.get()).isEqualTo(1);

        // 3. Write/mutating operation + ConnectionException -> NEVER retries
        AtomicInteger writeAttempts = new AtomicInteger(0);
        assertThatThrownBy(() -> executor.execute("ECS", "createServers", false, () -> {
            writeAttempts.incrementAndGet();
            throw new ConnectionException("socket timeout connecting");
        })).isInstanceOf(ConnectionException.class);
        assertThat(writeAttempts.get()).isEqualTo(1);

        ArgumentCaptor<CloudApiLog> logCaptor = ArgumentCaptor.forClass(CloudApiLog.class);
        verify(logMapper, times(3)).insert(logCaptor.capture());
        List<CloudApiLog> saved = logCaptor.getAllValues();

        assertThat(saved.get(0).getSuccess()).isTrue();
        assertThat(saved.get(0).getRetryCount()).isEqualTo(2);

        assertThat(saved.get(1).getSuccess()).isFalse();
        assertThat(saved.get(1).getHttpStatus()).isEqualTo(401);
        assertThat(saved.get(1).getErrorCategory()).isEqualTo(HuaweiCloudErrorTranslator.CAT_AUTH_FAILED);
        assertThat(saved.get(1).getRequestId()).isEqualTo("req-401-trace-001");
        assertThat(saved.get(1).getErrorMessage())
                .doesNotContain("TEST_AK_MASK_0001")
                .doesNotContain("TEST_SK_MASK_0001");

        assertThat(saved.get(2).getSuccess()).isFalse();
        assertThat(saved.get(2).getRetryCount()).isZero();
    }

    @Test
    void httpConfigFactoryAndLogRetentionCleanupWorkCorrectly() {
        IaasProperties iaasProps = new IaasProperties();
        iaasProps.getCloudHttp().setConnectTimeoutMs(5000);
        iaasProps.getCloudHttp().setReadTimeoutMs(15000);
        iaasProps.getCloudHttp().setMaxRetries(2);
        iaasProps.getCloudLog().setRetentionDays(14);
        iaasProps.getCloudLog().setMaxRows(200L);

        HuaweiCloudHttpConfigFactory factory = new HuaweiCloudHttpConfigFactory(iaasProps);
        HttpConfig sdkHttpConfig = factory.buildHttpConfig();
        assertThat(sdkHttpConfig.getConnectionTimeout()).isEqualTo(5);
        assertThat(sdkHttpConfig.getReadTimeout()).isEqualTo(15);
        assertThat(sdkHttpConfig.getHttpListeners()).hasSize(1);

        ObsConfiguration obsConfig = factory.buildObsConfiguration("https://obs.cn-north-4.myhuaweicloud.com");
        assertThat(obsConfig.getConnectionTimeout()).isEqualTo(5000);
        assertThat(obsConfig.getSocketTimeout()).isEqualTo(15000);
        assertThat(obsConfig.getMaxErrorRetry()).isEqualTo(2);

        assertThat(HuaweiCloudHttpConfigFactory.extractRequestId(Map.of("X-Request-Id", List.of("req-abc-123"))))
                .isEqualTo("req-abc-123");

        CloudApiLogMapper logMapper = mock(CloudApiLogMapper.class);
        when(logMapper.delete(any())).thenReturn(5);
        when(logMapper.selectCount(any())).thenReturn(203L);
        CloudApiLog old1 = new CloudApiLog();
        old1.setId(1L);
        CloudApiLog old2 = new CloudApiLog();
        old2.setId(2L);
        CloudApiLog old3 = new CloudApiLog();
        old3.setId(3L);
        when(logMapper.selectList(any())).thenReturn(List.of(old1, old2, old3));
        when(logMapper.deleteBatchIds(List.of(1L, 2L, 3L))).thenReturn(3);

        CloudApiLogService logService = new CloudApiLogService(logMapper, iaasProps, new CloudProperties());
        int deleted = logService.cleanupExpiredAndExcess(LocalDateTime.of(2026, 11, 29, 3, 30));
        assertThat(deleted).isEqualTo(8);
        verify(logMapper).deleteBatchIds(List.of(1L, 2L, 3L));
    }
}
