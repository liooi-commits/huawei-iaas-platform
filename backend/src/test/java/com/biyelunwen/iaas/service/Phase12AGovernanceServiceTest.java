package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.MockCloudPricingClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsSnapshot;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsSnapshotMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.FinOpsWasteScanVO;
import com.biyelunwen.iaas.vo.SecurityComplianceVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase12AGovernanceServiceTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private CloudSecurityGroupMapper cloudSecurityGroupMapper;
    @Mock
    private CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper;
    @Mock
    private CloudObsBucketMapper cloudObsBucketMapper;
    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private CloudEvsSnapshotMapper cloudEvsSnapshotMapper;
    @Mock
    private CloudEipMapper cloudEipMapper;
    @Mock
    private SysUserMapper sysUserMapper;

    private GovernanceService governanceService;

    @BeforeEach
    void setUp() {
        CloudPricingService pricingService = new CloudPricingService(new MockCloudPricingClient(), new CloudProperties());
        governanceService = new GovernanceService(
                cloudEcsInstanceMapper,
                cloudSecurityGroupMapper,
                cloudSecurityGroupRuleMapper,
                cloudObsBucketMapper,
                cloudEvsVolumeMapper,
                cloudEvsSnapshotMapper,
                cloudEipMapper,
                sysUserMapper,
                pricingService
        );
        UserContextHolder.set(UserSession.builder()
                .userId(2L)
                .username("student01")
                .roleCode("USER")
                .permissions(List.of("ecs:view"))
                .build());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void securityCheckCleanEnvironmentScores100Excellent() {
        CloudSecurityGroup sg = new CloudSecurityGroup();
        sg.setId(10L);
        sg.setUserId(2L);
        sg.setSgName("sg-prod-internal");

        CloudSecurityGroupRule safeRule = new CloudSecurityGroupRule();
        safeRule.setId(100L);
        safeRule.setSgId(10L);
        safeRule.setDirection("INGRESS");
        safeRule.setAction("allow");
        safeRule.setProtocol("TCP");
        safeRule.setPortRange("22");
        safeRule.setRemoteIpPrefix("10.0.0.0/8");

        CloudObsBucket bucket = new CloudObsBucket();
        bucket.setId(20L);
        bucket.setUserId(2L);
        bucket.setBucketName("private-archive");
        bucket.setAcl("PRIVATE");

        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(30L);
        ecs.setUserId(2L);
        ecs.setInstanceName("web-node-1");
        ecs.setStatus("RUNNING");
        ecs.setDeletionProtection(true);
        ecs.setAuthType("KEYPAIR");
        ecs.setAutoShutdownEnabled(1);

        SysUser u2 = new SysUser();
        u2.setId(2L);
        u2.setUsername("student01");

        when(cloudSecurityGroupMapper.selectList(any())).thenReturn(List.of(sg));
        when(cloudSecurityGroupRuleMapper.selectList(any())).thenReturn(List.of(safeRule));
        when(cloudObsBucketMapper.selectList(any())).thenReturn(List.of(bucket));
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(ecs));
        when(sysUserMapper.selectBatchIds(anyCollection())).thenReturn(List.of(u2));

        SecurityComplianceVO vo = governanceService.securityCheck(1L); // USER must ignore requestedUserId=1

        assertEquals(100, vo.getScore());
        assertEquals("EXCELLENT", vo.getGrade());
        assertEquals(3, vo.getScannedResourceCount());
        assertEquals(5, vo.getTotalRuleCount());
        assertEquals(5, vo.getPassedRuleCount());
        assertEquals(0, vo.getHighRiskCount());
        assertEquals(0, vo.getMediumRiskCount());
        assertEquals(0, vo.getLowRiskCount());
        assertTrue(vo.getFindings().isEmpty());
        assertTrue(vo.getRuleSummaries().stream().allMatch(SecurityComplianceVO.RuleSummary::isPassed));
    }

    @Test
    void securityCheckDeductionsRespectCapsAndSortHighFirst() {
        CloudSecurityGroup sg = new CloudSecurityGroup();
        sg.setId(11L);
        sg.setUserId(2L);
        sg.setSgName("sg-open");

        CloudSecurityGroupRule r1 = new CloudSecurityGroupRule();
        r1.setId(101L);
        r1.setSgId(11L);
        r1.setDirection("INGRESS");
        r1.setAction("allow");
        r1.setProtocol("TCP");
        r1.setPortRange("22");
        r1.setRemoteIpPrefix("0.0.0.0/0");

        CloudSecurityGroupRule r2 = new CloudSecurityGroupRule();
        r2.setId(102L);
        r2.setSgId(11L);
        r2.setDirection("INGRESS");
        r2.setAction("allow");
        r2.setProtocol("TCP");
        r2.setPortRange("3306");
        r2.setRemoteIpPrefix("0.0.0.0/0");

        CloudObsBucket b1 = new CloudObsBucket();
        b1.setId(21L);
        b1.setUserId(2L);
        b1.setBucketName("open-bucket-1");
        b1.setAcl("PUBLIC_READ");

        CloudObsBucket b2 = new CloudObsBucket();
        b2.setId(22L);
        b2.setUserId(2L);
        b2.setBucketName("open-bucket-2");
        b2.setAcl("PUBLIC_READ_WRITE");

        CloudObsBucket b3 = new CloudObsBucket();
        b3.setId(23L);
        b3.setUserId(2L);
        b3.setBucketName("open-bucket-3");
        b3.setAcl("PUBLIC-READ");

        CloudEcsInstance ecs1 = new CloudEcsInstance();
        ecs1.setId(31L);
        ecs1.setUserId(2L);
        ecs1.setInstanceName("ecs-weak-1");
        ecs1.setStatus("RUNNING");
        ecs1.setDeletionProtection(false);
        ecs1.setAuthType("PASSWORD");
        ecs1.setLeaseExpireAt(null);
        ecs1.setAutoShutdownEnabled(0);

        CloudEcsInstance ecs2 = new CloudEcsInstance();
        ecs2.setId(32L);
        ecs2.setUserId(2L);
        ecs2.setInstanceName("ecs-weak-2");
        ecs2.setStatus("STOPPED");
        ecs2.setDeletionProtection(null);
        ecs2.setAuthType("PASSWORD");
        ecs2.setLeaseExpireAt(LocalDateTime.now().plusDays(2));
        ecs2.setAutoShutdownEnabled(0);

        SysUser u2 = new SysUser();
        u2.setId(2L);
        u2.setUsername("student01");

        when(cloudSecurityGroupMapper.selectList(any())).thenReturn(List.of(sg));
        when(cloudSecurityGroupRuleMapper.selectList(any())).thenReturn(List.of(r1, r2));
        when(cloudObsBucketMapper.selectList(any())).thenReturn(List.of(b1, b2, b3));
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(ecs1, ecs2));
        when(sysUserMapper.selectBatchIds(anyCollection())).thenReturn(List.of(u2));

        SecurityComplianceVO vo = governanceService.securityCheck(null);

        // 5 HIGH -> capped at 60; 4 MEDIUM -> capped at 30; 1 LOW -> 3 => 100 - 60 - 30 - 3 = 7
        assertEquals(7, vo.getScore());
        assertEquals("CRITICAL", vo.getGrade());
        assertEquals(5, vo.getHighRiskCount());
        assertEquals(4, vo.getMediumRiskCount());
        assertEquals(1, vo.getLowRiskCount());
        assertEquals(0, vo.getPassedRuleCount());
        assertEquals(10, vo.getFindings().size());
        assertEquals("HIGH", vo.getFindings().get(0).getSeverity());
        assertEquals("LOW", vo.getFindings().get(vo.getFindings().size() - 1).getSeverity());
        assertFalse(vo.getRuleSummaries().get(0).isPassed());
        assertTrue(vo.getFindings().stream()
                .anyMatch(f -> "SG_HIGH_RISK_PORT".equals(f.getRuleCode()) && "/network?tab=sg".equals(f.getFixRoute())));
        assertTrue(vo.getFindings().stream()
                .anyMatch(f -> "OBS_PUBLIC_ACCESS".equals(f.getRuleCode()) && "/storage?tab=obs".equals(f.getFixRoute())));
    }

    @Test
    void scoreAndGradeThresholdsMatchFormula() {
        assertEquals(100, GovernanceService.calculateSecurityScore(0, 0, 0));
        assertEquals("EXCELLENT", GovernanceService.resolveGrade(90));
        assertEquals(85, GovernanceService.calculateSecurityScore(1, 0, 0));
        assertEquals("GOOD", GovernanceService.resolveGrade(85));
        assertEquals(74, GovernanceService.calculateSecurityScore(1, 1, 1));
        assertEquals("WARNING", GovernanceService.resolveGrade(74));
        assertEquals("CRITICAL", GovernanceService.resolveGrade(59));
    }

    @Test
    void wasteScanDetectsAllFourCategoriesAndRespectsThresholds() {
        LocalDateTime threeDaysAgo = LocalDateTime.now().minusDays(3);

        CloudEvsVolume evs = new CloudEvsVolume();
        evs.setId(1L);
        evs.setUserId(2L);
        evs.setVolumeName("orphan-data-1");
        evs.setVolumeType("GPSSD");
        evs.setSizeGb(100);
        evs.setStatus("AVAILABLE");
        evs.setAttachedEcsId(null);
        evs.setUpdatedAt(threeDaysAgo);

        CloudEip eip = new CloudEip();
        eip.setId(2L);
        eip.setUserId(2L);
        eip.setPublicIp("121.36.88.10");
        eip.setBandwidthMbps(5);
        eip.setChargeMode("BANDWIDTH");
        eip.setStatus("UNBOUND");
        eip.setBoundEcsId(null);
        eip.setUpdatedAt(threeDaysAgo);

        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(3L);
        ecs.setUserId(2L);
        ecs.setInstanceName("stopped-dev-box");
        ecs.setStatus("STOPPED");
        ecs.setSystemDiskGb(40);
        ecs.setSystemDiskType("GPSSD");
        ecs.setUpdatedAt(threeDaysAgo);

        CloudEvsSnapshot snap = new CloudEvsSnapshot();
        snap.setId(4L);
        snap.setUserId(2L);
        snap.setName("old-snap");
        snap.setSizeGb(50);
        snap.setStatus("AVAILABLE");
        snap.setUpdatedAt(threeDaysAgo);

        SysUser u2 = new SysUser();
        u2.setId(2L);
        u2.setUsername("student01");

        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(evs));
        when(cloudEipMapper.selectList(any())).thenReturn(List.of(eip));
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(ecs));
        when(cloudEvsSnapshotMapper.selectList(any())).thenReturn(List.of(snap));
        when(sysUserMapper.selectBatchIds(anyCollection())).thenReturn(List.of(u2));

        FinOpsWasteScanVO instant = governanceService.wasteScan(null, 0, 0);
        assertEquals(4, instant.getTotalWasteCount());
        assertEquals(new BigDecimal("176.40"), instant.getTotalMonthlyWaste());
        assertEquals(new BigDecimal("2116.80"), instant.getTotalAnnualWaste());
        assertEquals("CNY", instant.getCurrency());
        assertEquals(4, instant.getCategorySummaries().size());
        assertEquals("ORPHAN_EVS", instant.getItems().get(0).getCategory());
        assertEquals(new BigDecimal("72.00"), instant.getItems().get(0).getEstimatedMonthlyWaste());
        assertEquals("AGED_SNAPSHOT", instant.getItems().get(3).getCategory());
        assertEquals(new BigDecimal("7.20"), instant.getItems().get(3).getEstimatedMonthlyWaste());

        FinOpsWasteScanVO filteredOut = governanceService.wasteScan(null, 30, 30);
        assertEquals(0, filteredOut.getTotalWasteCount());
        assertEquals(new BigDecimal("0.00"), filteredOut.getTotalMonthlyWaste());
        assertEquals(new BigDecimal("0.00"), filteredOut.getTotalAnnualWaste());
        assertEquals(4, filteredOut.getCategorySummaries().size());
    }

    @Test
    void wasteScanRejectsInvalidThresholds() {
        assertThrows(BusinessException.class, () -> governanceService.wasteScan(null, -1, 30));
        assertThrows(BusinessException.class, () -> governanceService.wasteScan(null, 7, 366));
    }
}
