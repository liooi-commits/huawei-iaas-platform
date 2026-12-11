package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.MockCloudCesClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.vo.EcsMetricsVO;
import com.biyelunwen.iaas.vo.MetricDatapointVO;
import com.biyelunwen.iaas.vo.MetricSeriesVO;
import com.biyelunwen.iaas.vo.MockLoadProfileVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CesRealisticAndMockLoadTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private MockLoadProfileService mockLoadProfileService;
    private CloudProperties cloudProperties;
    private CesMonitorService cesMonitorService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        mockLoadProfileService = new MockLoadProfileService(stringRedisTemplate);
        cloudProperties = new CloudProperties();
        cloudProperties.setMode("mock");
        cesMonitorService = new CesMonitorService(
                cloudEcsInstanceMapper,
                new MockCloudCesClient(),
                stringRedisTemplate,
                objectMapper,
                new IaasProperties(),
                mockLoadProfileService,
                cloudProperties
        );
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void enforcesCreatedAtCutoffAndBootCpuBurst() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        LocalDateTime createdAt = LocalDateTime.now().minusMinutes(5);
        CloudEcsInstance freshVm = new CloudEcsInstance();
        freshVm.setId(30L);
        freshVm.setUserId(2L);
        freshVm.setCloudInstanceId("mock-ecs-fresh-30");
        freshVm.setInstanceName("fresh-vm");
        freshVm.setStatus("RUNNING");
        freshVm.setCreatedAt(createdAt);
        freshVm.setLastStartedAt(LocalDateTime.now().minusSeconds(20));

        when(cloudEcsInstanceMapper.selectById(30L)).thenReturn(freshVm);

        EcsMetricsVO vo = cesMonitorService.getEcsMetrics(30L, "1h", true);
        MetricSeriesVO cpuSeries = vo.getMetrics().get(0);
        long createdAtMs = CesMetricSupport.toEpochMs(createdAt);

        List<MetricDatapointVO> beforeCreation = cpuSeries.getDatapoints().stream()
                .filter(p -> p.getTimestamp() < createdAtMs)
                .toList();
        List<MetricDatapointVO> afterCreation = cpuSeries.getDatapoints().stream()
                .filter(p -> p.getTimestamp() >= createdAtMs)
                .toList();

        assertThat(beforeCreation).isNotEmpty();
        assertThat(beforeCreation).allSatisfy(p -> assertThat(p.getValue()).isNull());
        assertThat(afterCreation).isNotEmpty();
        assertThat(afterCreation).allSatisfy(p -> assertThat(p.getValue()).isNotNull());
        // Boot-up burst in first 20s produces elevated realistic CPU (45-68%)
        assertThat(cpuSeries.getLatestValue()).isBetween(45.0, 68.0);
        assertThat(vo.getMockLoadProfile()).isEqualTo("NORMAL");
    }

    @Test
    void injectsCpuSpikeEvictsCacheEnforces403AndRejectsHuaweiCloudMode() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance ownVm = new CloudEcsInstance();
        ownVm.setId(31L);
        ownVm.setUserId(2L);
        ownVm.setCloudInstanceId("mock-ecs-31");
        ownVm.setInstanceName("steady-vm");
        ownVm.setStatus("RUNNING");
        ownVm.setCreatedAt(LocalDateTime.now().minusHours(2));
        ownVm.setLastStartedAt(LocalDateTime.now().minusHours(2));
        when(cloudEcsInstanceMapper.selectById(31L)).thenReturn(ownVm);

        Set<String> cacheKeys = Set.of("iaas:ces:metrics:31:1h");
        when(stringRedisTemplate.keys("iaas:ces:metrics:31:*")).thenReturn(cacheKeys);

        // Steady-state baseline before injection
        EcsMetricsVO normalVo = cesMonitorService.getEcsMetrics(31L, "1h", true);
        assertThat(normalVo.getMetrics().get(0).getLatestValue()).isBetween(10.0, 26.0);

        // Inject CPU_SPIKE
        MockLoadProfileVO injected = cesMonitorService.injectMockLoadProfile(31L, "CPU_SPIKE");
        assertThat(injected.getProfile()).isEqualTo("CPU_SPIKE");
        assertThat(injected.isMockModeEnabled()).isTrue();
        verify(valueOperations).set(
                eq("iaas:mock:load:31"),
                eq("CPU_SPIKE"),
                eq(600L),
                eq(TimeUnit.SECONDS)
        );
        verify(stringRedisTemplate).delete(cacheKeys);

        when(valueOperations.get("iaas:mock:load:31")).thenReturn("CPU_SPIKE");
        EcsMetricsVO spikedVo = cesMonitorService.getEcsMetrics(31L, "1h", false);
        assertThat(spikedVo.getMockLoadProfile()).isEqualTo("CPU_SPIKE");
        assertThat(spikedVo.getMetrics().get(0).getLatestValue()).isBetween(88.0, 96.0);

        // Cross-user isolation -> 403
        CloudEcsInstance foreignVm = new CloudEcsInstance();
        foreignVm.setId(32L);
        foreignVm.setUserId(99L);
        foreignVm.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(32L)).thenReturn(foreignVm);

        assertThatThrownBy(() -> cesMonitorService.injectMockLoadProfile(32L, "CPU_SPIKE"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // Rejects in huaweicloud mode -> 400
        cloudProperties.setMode("huaweicloud");
        assertThatThrownBy(() -> cesMonitorService.injectMockLoadProfile(31L, "NORMAL"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }
}
