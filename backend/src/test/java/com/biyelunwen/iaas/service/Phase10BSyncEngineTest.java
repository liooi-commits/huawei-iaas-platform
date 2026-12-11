package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.cloud.CloudKeyPairClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.cloud.MockCloudKeyPairClient;
import com.biyelunwen.iaas.cloud.MockCloudNetworkClient;
import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.CloudResourceSyncRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.vo.CloudResourceSyncVO;
import com.biyelunwen.iaas.vo.CloudSyncTaskVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Phase10BSyncEngineTest {

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void reentrancyLockRejectsConcurrentTriggerWith409AndActiveTaskId() {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        CloudProperties props = new CloudProperties();
        props.setMode("mock");

        SysUserMapper sysUserMapper = mock(SysUserMapper.class);
        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        when(sysUserMapper.selectById(1L)).thenReturn(admin);
        UserContextHolder.set(UserSession.builder().userId(1L).username("admin").roleCode("ADMIN").build());

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(eq(CloudResourceSyncService.SYNC_LOCK_KEY), anyString(), anyLong(), eq(TimeUnit.SECONDS)))
                .thenReturn(Boolean.FALSE);
        when(valueOps.get(CloudResourceSyncService.SYNC_ACTIVE_TASK_KEY)).thenReturn("sync-active-777");

        CloudResourceSyncService service = new CloudResourceSyncService(
                props,
                new MockCloudKeyPairClient(),
                new MockCloudNetworkClient(),
                new MockCloudEcsClient(props),
                mock(CloudEvsClient.class),
                new MockCloudObsClient(props),
                mock(CloudKeyPairMapper.class),
                mock(CloudVpcMapper.class),
                mock(CloudSubnetMapper.class),
                mock(CloudSecurityGroupMapper.class),
                mock(CloudEcsInstanceMapper.class),
                mock(CloudEvsVolumeMapper.class),
                mock(CloudEipMapper.class),
                mock(CloudObsBucketMapper.class),
                sysUserMapper,
                new EcsCacheService(redis, om, new IaasProperties()),
                om,
                redis,
                new IaasProperties()
        );

        assertThatThrownBy(() -> service.startAsyncSync(new CloudResourceSyncRequest()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(ErrorCode.CONFLICT.getCode());
                    assertThat(be.getMessage()).contains("sync-active-777");
                });
    }

    @Test
    void fourWaveSyncPreservesDependencyOrderAndIsolatesEvsPartialFailure() {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        CloudProperties props = new CloudProperties();
        props.setMode("mock");

        List<String> waveTrace = new CopyOnWriteArrayList<>();

        CloudKeyPairClient kpClient = mock(CloudKeyPairClient.class);
        when(kpClient.listCloudKeyPairs()).thenAnswer(inv -> {
            waveTrace.add("KEYPAIR");
            return new MockCloudKeyPairClient().listCloudKeyPairs();
        });

        CloudNetworkClient netClient = mock(CloudNetworkClient.class);
        MockCloudNetworkClient mockNet = new MockCloudNetworkClient();
        when(netClient.listCloudVpcs()).thenAnswer(inv -> {
            waveTrace.add("VPC");
            return mockNet.listCloudVpcs();
        });
        when(netClient.listCloudSubnets()).thenAnswer(inv -> {
            waveTrace.add("SUBNET");
            return mockNet.listCloudSubnets();
        });
        when(netClient.listCloudSecurityGroups()).thenAnswer(inv -> {
            waveTrace.add("SECURITY_GROUP");
            return mockNet.listCloudSecurityGroups();
        });
        when(netClient.listCloudEips()).thenAnswer(inv -> {
            waveTrace.add("EIP");
            return mockNet.listCloudEips();
        });

        CloudEcsClient ecsClient = mock(CloudEcsClient.class);
        when(ecsClient.listCloudServers()).thenAnswer(inv -> {
            waveTrace.add("ECS");
            return new MockCloudEcsClient(props).listCloudServers();
        });

        ServiceResponseException evs403 = mock(ServiceResponseException.class);
        when(evs403.getHttpStatusCode()).thenReturn(403);
        when(evs403.getErrorCode()).thenReturn("AccessDenied");
        when(evs403.getErrorMsg()).thenReturn("No EVS permission");
        CloudEvsClient evsClient = mock(CloudEvsClient.class);
        when(evsClient.listCloudVolumes()).thenAnswer(inv -> {
            waveTrace.add("EVS");
            throw evs403;
        });

        CloudObsClient obsClient = mock(CloudObsClient.class);
        when(obsClient.listCloudBuckets()).thenAnswer(inv -> {
            waveTrace.add("OBS");
            return new MockCloudObsClient(props).listCloudBuckets();
        });

        CloudKeyPairMapper kpMapper = mock(CloudKeyPairMapper.class);
        CloudVpcMapper vpcMapper = mock(CloudVpcMapper.class);
        CloudSubnetMapper subnetMapper = mock(CloudSubnetMapper.class);
        CloudSecurityGroupMapper sgMapper = mock(CloudSecurityGroupMapper.class);
        CloudEcsInstanceMapper ecsMapper = mock(CloudEcsInstanceMapper.class);
        CloudEvsVolumeMapper evsMapper = mock(CloudEvsVolumeMapper.class);
        CloudEipMapper eipMapper = mock(CloudEipMapper.class);
        CloudObsBucketMapper obsMapper = mock(CloudObsBucketMapper.class);
        SysUserMapper sysUserMapper = mock(SysUserMapper.class);

        Map<String, CloudVpc> vpcStore = new java.util.concurrent.ConcurrentHashMap<>();
        Map<String, CloudSubnet> subnetStore = new java.util.concurrent.ConcurrentHashMap<>();
        Map<String, CloudSecurityGroup> sgStore = new java.util.concurrent.ConcurrentHashMap<>();
        Map<String, CloudKeyPair> kpStore = new java.util.concurrent.ConcurrentHashMap<>();
        Map<String, CloudEcsInstance> ecsStore = new java.util.concurrent.ConcurrentHashMap<>();

        AtomicLong seq = new AtomicLong(100);
        when(kpMapper.selectOne(any())).thenAnswer(inv -> kpStore.get("cloud-existing-key"));
        when(kpMapper.insert(any(CloudKeyPair.class))).thenAnswer(inv -> {
            CloudKeyPair e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            kpStore.put(e.getCloudKeypairName(), e);
            return 1;
        });
        when(vpcMapper.selectOne(any())).thenAnswer(inv -> vpcStore.get("cloud-vpc-existing-01"));
        when(vpcMapper.insert(any(CloudVpc.class))).thenAnswer(inv -> {
            CloudVpc e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            vpcStore.put(e.getCloudVpcId(), e);
            return 1;
        });
        when(subnetMapper.selectOne(any())).thenAnswer(inv -> subnetStore.get("cloud-subnet-existing-01"));
        when(subnetMapper.insert(any(CloudSubnet.class))).thenAnswer(inv -> {
            CloudSubnet e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            subnetStore.put(e.getCloudSubnetId(), e);
            return 1;
        });
        when(sgMapper.selectOne(any())).thenAnswer(inv -> sgStore.get("cloud-sg-existing-01"));
        when(sgMapper.insert(any(CloudSecurityGroup.class))).thenAnswer(inv -> {
            CloudSecurityGroup e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            sgStore.put(e.getCloudSgId(), e);
            return 1;
        });
        when(ecsMapper.selectOne(any())).thenAnswer(inv -> ecsStore.get("cloud-ecs-existing-01"));
        when(ecsMapper.insert(any(CloudEcsInstance.class))).thenAnswer(inv -> {
            CloudEcsInstance e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            ecsStore.put(e.getCloudInstanceId(), e);
            return 1;
        });
        when(eipMapper.insert(any(CloudEip.class))).thenAnswer(inv -> {
            CloudEip e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            return 1;
        });
        when(obsMapper.insert(any(CloudObsBucket.class))).thenAnswer(inv -> {
            CloudObsBucket e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            return 1;
        });

        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        when(sysUserMapper.selectById(1L)).thenReturn(admin);
        UserContextHolder.set(UserSession.builder().userId(1L).username("admin").roleCode("ADMIN").build());

        CloudResourceSyncService syncService = new CloudResourceSyncService(
                props, kpClient, netClient, ecsClient, evsClient, obsClient,
                kpMapper, vpcMapper, subnetMapper, sgMapper, ecsMapper, evsMapper, eipMapper, obsMapper,
                sysUserMapper, new EcsCacheService(null, om, new IaasProperties()), om
        );

        CloudResourceSyncVO res = syncService.syncCloudResources(null);
        assertThat(res.getStatus()).isEqualTo(CloudSyncTaskVO.STATUS_PARTIAL_SUCCESS);
        assertThat(res.getProgressPercent()).isEqualTo(100);
        assertThat(res.getTotalImported()).isEqualTo(7);
        assertThat(res.getTotalFailed()).isEqualTo(1);

        var evsDetail = res.getDetails().stream()
                .filter(d -> "EVS".equals(d.getResourceType()))
                .findFirst()
                .orElseThrow();
        assertThat(evsDetail.getStatus()).isEqualTo("FAILED");
        assertThat(evsDetail.getErrorCategory()).isEqualTo(HuaweiCloudErrorTranslator.CAT_IAM_PERMISSION_DENIED);
        // Existing local EVS records MUST NOT be wiped on cloud API failure
        verify(evsMapper, never()).delete(any());
        verify(evsMapper, never()).deleteById(any(CloudEvsVolume.class));
        verify(evsMapper, never()).deleteBatchIds(any());

        // Strict wave ordering: Wave 1 before Wave 2 before Wave 3 before Wave 4
        int maxWave1 = Math.max(waveTrace.indexOf("KEYPAIR"), Math.max(waveTrace.indexOf("VPC"), waveTrace.indexOf("OBS")));
        int minWave2 = Math.min(waveTrace.indexOf("SUBNET"), waveTrace.indexOf("SECURITY_GROUP"));
        int maxWave2 = Math.max(waveTrace.indexOf("SUBNET"), waveTrace.indexOf("SECURITY_GROUP"));
        int wave3 = waveTrace.indexOf("ECS");
        int minWave4 = Math.min(waveTrace.indexOf("EVS"), waveTrace.indexOf("EIP"));
        assertThat(maxWave1).isLessThan(minWave2);
        assertThat(maxWave2).isLessThan(wave3);
        assertThat(wave3).isLessThan(minWave4);
    }

    @Test
    void asyncSyncProgressPollingReachesCompletedAndRejectsUnknownTaskWith404() throws Exception {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        CloudProperties props = new CloudProperties();
        props.setMode("mock");

        SysUserMapper sysUserMapper = mock(SysUserMapper.class);
        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        when(sysUserMapper.selectById(1L)).thenReturn(admin);
        UserContextHolder.set(UserSession.builder().userId(1L).username("admin").roleCode("ADMIN").build());

        CloudVpcMapper vpcMapper = mock(CloudVpcMapper.class);
        Map<String, CloudVpc> vpcStore = new java.util.concurrent.ConcurrentHashMap<>();
        AtomicLong seq = new AtomicLong(500);
        when(vpcMapper.selectOne(any())).thenAnswer(inv -> vpcStore.get("cloud-vpc-existing-01"));
        when(vpcMapper.insert(any(CloudVpc.class))).thenAnswer(inv -> {
            CloudVpc e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            vpcStore.put(e.getCloudVpcId(), e);
            return 1;
        });

        CloudResourceSyncService syncService = new CloudResourceSyncService(
                props,
                new MockCloudKeyPairClient(),
                new MockCloudNetworkClient(),
                new MockCloudEcsClient(props),
                new com.biyelunwen.iaas.cloud.MockCloudEvsClient(),
                new MockCloudObsClient(props),
                mock(CloudKeyPairMapper.class),
                vpcMapper,
                mock(CloudSubnetMapper.class),
                mock(CloudSecurityGroupMapper.class),
                mock(CloudEcsInstanceMapper.class),
                mock(CloudEvsVolumeMapper.class),
                mock(CloudEipMapper.class),
                mock(CloudObsBucketMapper.class),
                sysUserMapper,
                new EcsCacheService(null, om, new IaasProperties()),
                om
        );

        CloudSyncTaskVO started = syncService.startAsyncSync(new CloudResourceSyncRequest());
        assertThat(started.getTaskId()).startsWith("sync-");
        assertThat(started.getTotalWaves()).isEqualTo(4);
        assertThat(started.getDetails()).hasSize(8);

        CloudSyncTaskVO latest = started;
        for (int i = 0; i < 40; i++) {
            latest = syncService.getAsyncSyncTask(started.getTaskId());
            if (!CloudSyncTaskVO.STATUS_RUNNING.equals(latest.getStatus())) {
                break;
            }
            Thread.sleep(25L);
        }

        assertThat(latest.getStatus()).isEqualTo(CloudSyncTaskVO.STATUS_COMPLETED);
        assertThat(latest.getProgressPercent()).isEqualTo(100);
        assertThat(latest.getTotalImported()).isEqualTo(8);
        assertThat(latest.getFinishedAt()).isNotNull();

        assertThatThrownBy(() -> syncService.getAsyncSyncTask("sync-non-existent"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }
}
