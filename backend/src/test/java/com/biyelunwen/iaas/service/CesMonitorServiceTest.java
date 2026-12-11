package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.MockCloudCesClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EcsMetricsVO;
import com.biyelunwen.iaas.vo.MetricSeriesVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CesMonitorServiceTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    @Spy
    private MockCloudCesClient mockCloudCesClient = new MockCloudCesClient();

    private ObjectMapper objectMapper;
    private CesMonitorService cesMonitorService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        IaasProperties iaasProperties = new IaasProperties();
        cesMonitorService = new CesMonitorService(
                cloudEcsInstanceMapper,
                mockCloudCesClient,
                stringRedisTemplate,
                objectMapper,
                iaasProperties
        );
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void returnsFiveMetricsCachesInRedisAndBypassesOnForceRefresh() throws Exception {
        setUser(2L, "student01", "USER");
        CloudEcsInstance ecs = runningEcs(10L, 2L, "mock-ecs-10", "web-01");
        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(ecs);
        when(valueOperations.get("iaas:ces:metrics:10:1h")).thenReturn(null);

        EcsMetricsVO first = cesMonitorService.getEcsMetrics(10L, "1h", false);

        assertThat(first.getMetrics()).hasSize(5);
        assertThat(first.getMetrics())
                .extracting(MetricSeriesVO::getMetricName)
                .containsExactly(
                        "cpu_util",
                        "disk_read_bytes_rate",
                        "disk_write_bytes_rate",
                        "network_incoming_bytes_rate",
                        "network_outgoing_bytes_rate"
                );
        verify(mockCloudCesClient, times(1)).queryEcsMetrics("mock-ecs-10", "web-01", "1h");
        verify(valueOperations).set(eq("iaas:ces:metrics:10:1h"), anyString(), eq(30L), eq(TimeUnit.SECONDS));

        String cachedJson = objectMapper.writeValueAsString(first);
        when(valueOperations.get("iaas:ces:metrics:10:1h")).thenReturn(cachedJson);

        EcsMetricsVO cached = cesMonitorService.getEcsMetrics(10L, "1h", false);
        assertThat(cached.getMetrics()).hasSize(5);
        verify(mockCloudCesClient, times(1)).queryEcsMetrics("mock-ecs-10", "web-01", "1h");

        cesMonitorService.getEcsMetrics(10L, "1h", true);
        verify(mockCloudCesClient, times(2)).queryEcsMetrics("mock-ecs-10", "web-01", "1h");
    }

    @Test
    void fallsBackGracefullyWhenRedisThrows() {
        setUser(2L, "student01", "USER");
        CloudEcsInstance ecs = runningEcs(11L, 2L, "mock-ecs-11", "web-02");
        when(cloudEcsInstanceMapper.selectById(11L)).thenReturn(ecs);
        when(stringRedisTemplate.opsForValue()).thenThrow(new RedisConnectionFailureException("Redis down"));

        EcsMetricsVO vo = cesMonitorService.getEcsMetrics(11L, "15m", false);

        assertThat(vo.getMetrics()).hasSize(5);
        assertThat(vo.getRange()).isEqualTo("15m");
        verify(mockCloudCesClient).queryEcsMetrics("mock-ecs-11", "web-02", "15m");
    }

    @Test
    void returnsFlatZerosForStoppedEcsRejectsInvalidRangeAndEnforcesOwnership() {
        setUser(2L, "student01", "USER");
        CloudEcsInstance stopped = runningEcs(12L, 2L, "mock-ecs-12", "stopped-vm");
        stopped.setStatus("STOPPED");
        when(cloudEcsInstanceMapper.selectById(12L)).thenReturn(stopped);

        EcsMetricsVO zeroVo = cesMonitorService.getEcsMetrics(12L, "1h", false);
        assertThat(zeroVo.getMetrics()).hasSize(5);
        assertThat(zeroVo.getMetrics()).allSatisfy(series -> {
            assertThat(series.getLatestValue()).isZero();
            assertThat(series.getMaxValue()).isZero();
            assertThat(series.getDatapoints()).isNotEmpty();
        });
        verifyNoInteractions(mockCloudCesClient);

        assertThatThrownBy(() -> cesMonitorService.getEcsMetrics(12L, "7d", false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        CloudEcsInstance otherUserEcs = runningEcs(13L, 99L, "mock-ecs-99", "other-vm");
        when(cloudEcsInstanceMapper.selectById(13L)).thenReturn(otherUserEcs);

        assertThatThrownBy(() -> cesMonitorService.getEcsMetrics(13L, "1h", false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    void mockClientSupportsHighLoadAndFailCloudHooks() {
        CloudCesClient client = new MockCloudCesClient();

        List<MetricSeriesVO> highLoad = client.queryEcsMetrics("mock-high-load-1", "high-load-box", "15m");
        MetricSeriesVO cpu = highLoad.get(0);
        assertThat(cpu.getMetricName()).isEqualTo("cpu_util");
        assertThat(cpu.getLatestValue()).isBetween(88.0, 96.0);
        assertThat(client.queryLatestMetric("mock-high-load-1", "high-load-box", "cpu_util"))
                .isBetween(88.0, 96.0);

        assertThatThrownBy(() -> client.queryEcsMetrics("mock-fail-cloud-1", "normal", "1h"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.CLOUD_API_ERROR.getCode());
    }

    private CloudEcsInstance runningEcs(Long id, Long userId, String cloudId, String name) {
        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(id);
        ecs.setUserId(userId);
        ecs.setCloudInstanceId(cloudId);
        ecs.setInstanceName(name);
        ecs.setStatus("RUNNING");
        return ecs;
    }

    private void setUser(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .permissions(List.of("monitor:manage"))
                .build());
    }
}
