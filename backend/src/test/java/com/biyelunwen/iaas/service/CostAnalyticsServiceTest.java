package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.CostEstimateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.CostEstimateVO;
import com.biyelunwen.iaas.vo.CostOverviewVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CostAnalyticsServiceTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private CloudEipMapper cloudEipMapper;

    private CloudProperties cloudProperties;
    private CostAnalyticsService costAnalyticsService;

    @BeforeEach
    void setUp() {
        cloudProperties = new CloudProperties();
        cloudProperties.setMode("mock");
        costAnalyticsService = new CostAnalyticsService(
                cloudEcsInstanceMapper,
                cloudEvsVolumeMapper,
                cloudEipMapper,
                cloudProperties
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void estimatesOfficialCustomAndMatchedHourlyDailyMonthlyCosts() {
        CostEstimateRequest officialReq = new CostEstimateRequest();
        officialReq.setVcpu(4);
        officialReq.setMemoryGb(8);
        officialReq.setSystemDiskGb(80);
        officialReq.setSystemDiskType("SSD");

        CostEstimateVO officialVo = costAnalyticsService.estimateCost(officialReq);
        assertThat(officialVo.getResolvedFlavor()).isEqualTo("c6.xlarge.2");
        assertThat(officialVo.isOfficialMatch()).isTrue();
        assertThat(officialVo.isCompatibleWithCurrentMode()).isTrue();
        assertThat(officialVo.getComputeHourly()).isEqualTo(0.58);
        assertThat(officialVo.getDiskHourly()).isEqualTo(0.12);
        assertThat(officialVo.getHourlyCost()).isEqualTo(0.70);
        assertThat(officialVo.getDailyCost()).isEqualTo(16.80);
        assertThat(officialVo.getMonthlyCost()).isEqualTo(504.00);

        // Non-standard 2C16G under huaweicloud mode without autoMatch -> compatible=false
        cloudProperties.setMode("huaweicloud");
        CostEstimateRequest nonStdReq = new CostEstimateRequest();
        nonStdReq.setVcpu(2);
        nonStdReq.setMemoryGb(16);
        nonStdReq.setAutoMatchOfficialFlavor(false);

        CostEstimateVO nonStdVo = costAnalyticsService.estimateCost(nonStdReq);
        assertThat(nonStdVo.getResolvedFlavor()).isEqualTo("custom-2c16g");
        assertThat(nonStdVo.isCompatibleWithCurrentMode()).isFalse();

        // With autoMatchOfficialFlavor=true -> upgrades to c6.xlarge.4 (4C16G)
        nonStdReq.setAutoMatchOfficialFlavor(true);
        CostEstimateVO matchedVo = costAnalyticsService.estimateCost(nonStdReq);
        assertThat(matchedVo.getResolvedFlavor()).isEqualTo("c6.xlarge.4");
        assertThat(matchedVo.getResolvedVcpu()).isEqualTo(4);
        assertThat(matchedVo.isCompatibleWithCurrentMode()).isTrue();
    }

    @Test
    void aggregatesActiveCostOverviewAndSavedIdleCostWithRbacScoping() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance running = new CloudEcsInstance();
        running.setId(1L);
        running.setUserId(2L);
        running.setInstanceName("web-01");
        running.setFlavorId("s6.large.2"); // 2C4G -> 0.28/h compute
        running.setVcpu(2);
        running.setMemoryGb(4);
        running.setSystemDiskGb(40); // GPSSD -> 0.04/h disk
        running.setSystemDiskType("GPSSD");
        running.setStatus("RUNNING");
        running.setAutoShutdownEnabled(1);
        running.setSavedIdleHours(8);

        CloudEcsInstance stopped = new CloudEcsInstance();
        stopped.setId(2L);
        stopped.setUserId(2L);
        stopped.setInstanceName("idle-02");
        stopped.setFlavorId("s6.small.1"); // 1C1G -> 0.08/h compute when running
        stopped.setVcpu(1);
        stopped.setMemoryGb(1);
        stopped.setSystemDiskGb(40); // GPSSD -> 0.04/h disk
        stopped.setSystemDiskType("GPSSD");
        stopped.setStatus("STOPPED");
        stopped.setAutoShutdownEnabled(1);
        stopped.setLeaseExpireAt(LocalDateTime.now().plusHours(12));
        stopped.setSavedIdleHours(16);

        CloudEvsVolume evs = new CloudEvsVolume();
        evs.setId(10L);
        evs.setUserId(2L);
        evs.setSizeGb(100);
        evs.setVolumeType("GPSSD"); // 0.10/h
        evs.setStatus("AVAILABLE");

        CloudEip eip = new CloudEip();
        eip.setId(20L);
        eip.setUserId(2L);
        eip.setBandwidthMbps(4); // 0.02 + 0.015 * 4 = 0.08/h
        eip.setStatus("BOUND");

        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(running, stopped));
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(evs));
        when(cloudEipMapper.selectList(any())).thenReturn(List.of(eip));

        CostOverviewVO overview = costAnalyticsService.getCostOverview();

        assertThat(overview.getRunningEcsCount()).isEqualTo(1);
        assertThat(overview.getStoppedEcsCount()).isEqualTo(1);
        assertThat(overview.getAutoShutdownProtectedCount()).isEqualTo(2);
        assertThat(overview.getLeaseProtectedCount()).isEqualTo(1);
        assertThat(overview.getComputeHourlyCost()).isEqualTo(0.28);
        assertThat(overview.getStorageHourlyCost()).isEqualTo(0.18); // 0.04 + 0.04 + 0.10
        assertThat(overview.getNetworkHourlyCost()).isEqualTo(0.08);
        assertThat(overview.getCurrentHourlyCost()).isEqualTo(0.54);
        assertThat(overview.getEstimatedDailyCost()).isEqualTo(12.96);
        assertThat(overview.getTotalSavedIdleHours()).isEqualTo(24);
        // Saved cost: 0.28 * 8 + 0.08 * 16 = 2.24 + 1.28 = 3.52
        assertThat(overview.getTotalSavedCost()).isEqualTo(3.52);
        assertThat(overview.getTopCostInstances()).hasSize(2);
        assertThat(overview.getTopCostInstances().get(0).getName()).isEqualTo("web-01");
    }
}
