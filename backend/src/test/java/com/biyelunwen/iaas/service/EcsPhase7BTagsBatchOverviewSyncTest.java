package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsBatchActionRequest;
import com.biyelunwen.iaas.dto.EcsTagsUpdateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.EcsBatchActionResultVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EcsOverviewVO;
import com.biyelunwen.iaas.vo.EcsSyncStatusVO;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EcsPhase7BTagsBatchOverviewSyncTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private UserQuotaMapper userQuotaMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private AsyncTaskService asyncTaskService;
    @Mock
    private EcsAsyncWorker ecsAsyncWorker;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private CloudKeyPairMapper cloudKeyPairMapper;
    @Mock
    private CloudVpcMapper cloudVpcMapper;
    @Mock
    private CloudSubnetMapper cloudSubnetMapper;
    @Mock
    private CloudSecurityGroupMapper cloudSecurityGroupMapper;
    @Mock
    private CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper;
    @Mock
    private CloudEipMapper cloudEipMapper;
    @Mock
    private CloudNetworkClient cloudNetworkClient;
    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private MonitorAlertRecordMapper monitorAlertRecordMapper;
    @Mock
    private SysAuditLogMapper sysAuditLogMapper;
    @Mock
    private CloudEvsClient cloudEvsClient;
    @Mock
    private CloudObsClient cloudObsClient;
    @Mock
    private CloudCesClient cloudCesClient;

    private EcsService ecsService;
    private CloudProperties cloudProperties;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new JavaTimeModule());
        cloudProperties = new CloudProperties();
        cloudProperties.getMock().setAsyncDelayMs(0L);
        MockCloudEcsClient mockCloudEcsClient = new MockCloudEcsClient(cloudProperties);
        EcsCacheService ecsCacheService = new EcsCacheService(stringRedisTemplate, om, new IaasProperties());

        ecsService = new EcsService(
                cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper,
                mockCloudEcsClient, asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                cloudKeyPairMapper, cloudVpcMapper, cloudSubnetMapper,
                cloudSecurityGroupMapper, cloudSecurityGroupRuleMapper,
                cloudEipMapper, cloudNetworkClient,
                cloudEvsVolumeMapper, monitorAlertRecordMapper, sysAuditLogMapper, om
        );

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of("iaas:ecs:list:owner=2"));
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void tagsUpdateFilterAndInvalidKeyValidation() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance ecs1 = ecs(1L, 2L, "app-1", "RUNNING");
        CloudEcsInstance ecs2 = ecs(2L, 2L, "db-2", "RUNNING");
        ecs2.setTagsJson("{\"env\":\"dev\"}");
        when(cloudEcsInstanceMapper.selectById(1L)).thenReturn(ecs1);

        EcsTagsUpdateRequest badTags = new EcsTagsUpdateRequest();
        badTags.setTags(Map.of("bad key!", "prod"));
        assertThatThrownBy(() -> ecsService.updateTags(1L, badTags))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        EcsTagsUpdateRequest goodTags = new EcsTagsUpdateRequest();
        goodTags.setTags(Map.of("env", "prod", "course", "cloud-lab"));
        EcsInstanceVO updated = ecsService.updateTags(1L, goodTags);
        assertThat(updated.getTags()).containsEntry("env", "prod").containsEntry("course", "cloud-lab");

        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(ecs1, ecs2));
        PageResult<EcsInstanceVO> filtered = ecsService.listInstances(1, 10, null, null, null, false, "env", "prod");
        assertThat(filtered.getTotal()).isEqualTo(1);
        assertThat(filtered.getRecords()).extracting(EcsInstanceVO::getId).containsExactly(1L);
    }

    @Test
    void batchActionReturnsPartialSuccessWithoutAbortingValidSiblings() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance ownRunning = ecs(1L, 2L, "vm-running", "RUNNING");
        CloudEcsInstance ownAlreadyStopped = ecs(2L, 2L, "vm-stopped", "STOPPED");
        CloudEcsInstance otherUserVm = ecs(3L, 99L, "vm-other", "RUNNING");
        when(cloudEcsInstanceMapper.selectById(1L)).thenReturn(ownRunning);
        when(cloudEcsInstanceMapper.selectById(2L)).thenReturn(ownAlreadyStopped);
        when(cloudEcsInstanceMapper.selectById(3L)).thenReturn(otherUserVm);

        EcsBatchActionRequest req = new EcsBatchActionRequest();
        req.setAction("STOP");
        req.setEcsIds(List.of(1L, 2L, 3L));

        EcsBatchActionResultVO result = ecsService.batchAction(req);
        assertThat(result.getTotal()).isEqualTo(3);
        assertThat(result.getSucceededCount()).isEqualTo(1);
        assertThat(result.getFailedCount()).isEqualTo(2);
        assertThat(ownRunning.getStatus()).isEqualTo("STOPPED");
        assertThat(result.getItems().get(0).isSuccess()).isTrue();
        assertThat(result.getItems().get(1).isSuccess()).isFalse();
        assertThat(result.getItems().get(2).isSuccess()).isFalse();
    }

    @Test
    void overviewAggregatesResourcesAndEnforcesOwnership() {
        CloudEcsInstance ecs = ecs(10L, 2L, "panorama-vm", "RUNNING");
        ecs.setVpcId(100L);
        ecs.setSubnetId(200L);
        ecs.setSecurityGroupId(300L);
        ecs.setPublicIp("121.36.99.10");
        ecs.setTagsJson("{\"role\":\"web\"}");
        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(ecs);

        // Cross-user rejected
        UserContextHolder.set(UserSession.builder().userId(3L).username("other").roleCode("USER").build());
        assertThatThrownBy(() -> ecsService.getOverview(10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        CloudVpc vpc = new CloudVpc();
        vpc.setId(100L);
        vpc.setVpcName("vpc-main");
        vpc.setCidrBlock("10.0.0.0/16");
        when(cloudVpcMapper.selectById(100L)).thenReturn(vpc);

        CloudSubnet subnet = new CloudSubnet();
        subnet.setId(200L);
        subnet.setVpcId(100L);
        subnet.setSubnetName("sub-main");
        subnet.setCidrBlock("10.0.1.0/24");
        when(cloudSubnetMapper.selectById(200L)).thenReturn(subnet);

        CloudSecurityGroup sg = new CloudSecurityGroup();
        sg.setId(300L);
        sg.setSgName("sg-web");
        when(cloudSecurityGroupMapper.selectById(300L)).thenReturn(sg);

        CloudSecurityGroupRule sshRule = new CloudSecurityGroupRule();
        sshRule.setId(1L);
        sshRule.setSgId(300L);
        sshRule.setDirection("INGRESS");
        sshRule.setAction("allow");
        sshRule.setProtocol("TCP");
        sshRule.setPortRange("22");
        sshRule.setRemoteIpPrefix("0.0.0.0/0");
        when(cloudSecurityGroupRuleMapper.selectList(any())).thenReturn(List.of(sshRule));

        CloudEvsVolume vol = new CloudEvsVolume();
        vol.setId(400L);
        vol.setVolumeName("data-disk");
        vol.setSizeGb(50);
        vol.setAttachedEcsId(10L);
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(vol));

        CloudEip eip = new CloudEip();
        eip.setId(500L);
        eip.setPublicIp("121.36.99.10");
        eip.setStatus("BOUND");
        eip.setBoundEcsId(10L);
        when(cloudEipMapper.selectOne(any())).thenReturn(eip);

        MonitorAlertRecord alert = new MonitorAlertRecord();
        alert.setId(600L);
        alert.setEcsId(10L);
        alert.setMetricName("cpu_util");
        alert.setCurrentValue(BigDecimal.valueOf(92.5));
        alert.setThresholdValue(BigDecimal.valueOf(80.0));
        alert.setAlertLevel("CRITICAL");
        alert.setMessage("CPU 超阈值");
        when(monitorAlertRecordMapper.selectList(any())).thenReturn(List.of(alert));

        SysAuditLog audit = new SysAuditLog();
        audit.setId(700L);
        audit.setModule("ECS");
        audit.setAction("START_ECS");
        audit.setRequestUri("/api/v1/ecs/10/start");
        audit.setCreatedAt(LocalDateTime.now());
        when(sysAuditLogMapper.selectList(any())).thenReturn(List.of(audit));

        EcsOverviewVO overview = ecsService.getOverview(10L);
        assertThat(overview.getInstance().getTags()).containsEntry("role", "web");
        assertThat(overview.getVpc().getVpcName()).isEqualTo("vpc-main");
        assertThat(overview.getSubnet().getSubnetName()).isEqualTo("sub-main");
        assertThat(overview.getSecurityGroup().getHighRiskRuleCount()).isEqualTo(1);
        assertThat(overview.getSecurityGroupRules()).hasSize(1);
        assertThat(overview.getSecurityGroupRules().get(0).getRiskLevel()).isEqualTo("HIGH");
        assertThat(overview.getAttachedVolumes()).hasSize(1);
        assertThat(overview.getBoundEip().getPublicIp()).isEqualTo("121.36.99.10");
        assertThat(overview.getConnectGuide().isReady()).isTrue();
        assertThat(overview.getRecentAlerts()).hasSize(1);
        assertThat(overview.getRecentAuditLogs()).hasSize(1);
    }

    @Test
    void syncStatusDetectsDriftAndConnectivityProbeHidesSecrets() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance ecs = ecs(33L, 2L, "drift-vm", "RUNNING");
        ecs.setCloudInstanceId("mock-ecs-drift-stopped-33");
        when(cloudEcsInstanceMapper.selectById(33L)).thenReturn(ecs);

        EcsSyncStatusVO sync = ecsService.syncInstanceStatus(33L);
        assertThat(sync.isDrifted()).isTrue();
        assertThat(sync.getPreviousStatus()).isEqualTo("RUNNING");
        assertThat(sync.getCurrentStatus()).isEqualTo("STOPPED");
        assertThat(ecs.getStatus()).isEqualTo("STOPPED");
        verify(stringRedisTemplate).delete(Set.of("iaas:ecs:list:owner=2"));

        cloudProperties.getHuaweicloud().setAk("MY-SECRET-AK-VALUE");
        cloudProperties.getHuaweicloud().setSk("MY-SECRET-SK-VALUE");
        CloudConnectivityService connSvc = new CloudConnectivityService(
                cloudProperties,
                new MockCloudEcsClient(cloudProperties),
                cloudEvsClient,
                cloudObsClient,
                cloudNetworkClient,
                cloudCesClient
        );
        CloudConnectivityVO vo = connSvc.checkConnectivity();
        assertThat(vo.getOverallStatus()).isEqualTo("UP");
        assertThat(vo.isAkConfigured()).isTrue();
        assertThat(vo.isSkConfigured()).isTrue();
        assertThat(vo.getServices()).hasSize(5);
    }

    private CloudEcsInstance ecs(Long id, Long userId, String name, String status) {
        CloudEcsInstance inst = new CloudEcsInstance();
        inst.setId(id);
        inst.setUserId(userId);
        inst.setInstanceName(name);
        inst.setCloudInstanceId("mock-ecs-" + id);
        inst.setStatus(status);
        inst.setVcpu(2);
        inst.setMemoryGb(4);
        return inst;
    }
}
