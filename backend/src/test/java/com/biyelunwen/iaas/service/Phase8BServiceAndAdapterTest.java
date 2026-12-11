package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCatalogClient;
import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.cloud.HuaweiCloudEcsClient;
import com.biyelunwen.iaas.cloud.MockCloudCatalogClient;
import com.biyelunwen.iaas.cloud.MockCloudCesClient;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.cloud.MockCloudEvsClient;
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
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.CloudResourceSyncVO;
import com.biyelunwen.iaas.vo.EcsRemoteConsoleVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.GetServerRemoteConsoleOption;
import com.huaweicloud.sdk.ecs.v2.model.ServerRemoteConsole;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRemoteConsoleRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRemoteConsoleResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase8BServiceAndAdapterTest {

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

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void remoteConsoleAllowsRunningChecksOwnershipRejectsStoppedAndCallsHuaweiSdk() {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        CloudProperties props = new CloudProperties();
        props.setMode("mock");
        EcsCacheService cacheService = new EcsCacheService(stringRedisTemplate, om, new IaasProperties());
        MockCloudEcsClient mockEcs = new MockCloudEcsClient(props);

        EcsService ecsService = new EcsService(
                cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper,
                mockEcs, asyncTaskService, ecsAsyncWorker, cacheService, props);

        CloudEcsInstance running = new CloudEcsInstance();
        running.setId(10L);
        running.setUserId(2L);
        running.setInstanceName("web-01");
        running.setCloudInstanceId("mock-ecs-10");
        running.setStatus("RUNNING");

        CloudEcsInstance stopped = new CloudEcsInstance();
        stopped.setId(11L);
        stopped.setUserId(2L);
        stopped.setInstanceName("web-stopped");
        stopped.setCloudInstanceId("mock-ecs-11");
        stopped.setStatus("STOPPED");

        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(running);
        when(cloudEcsInstanceMapper.selectById(11L)).thenReturn(stopped);

        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        EcsRemoteConsoleVO console = ecsService.getRemoteConsole(10L);
        assertThat(console.getProtocol()).isEqualTo("vnc");
        assertThat(console.getType()).isEqualTo("novnc");
        assertThat(console.getUrl()).isEqualTo("mock://novnc-console/mock-ecs-10");

        assertThatThrownBy(() -> ecsService.getRemoteConsole(11L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CONFLICT.getCode());

        UserContextHolder.set(UserSession.builder().userId(3L).username("other").roleCode("USER").build());
        assertThatThrownBy(() -> ecsService.getRemoteConsole(10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // Real HuaweiCloudEcsClient SDK invocation via mock EcsClient
        EcsClient sdkMock = mock(EcsClient.class);
        when(sdkMock.showServerRemoteConsole(any(ShowServerRemoteConsoleRequest.class))).thenReturn(
                new ShowServerRemoteConsoleResponse().withRemoteConsole(
                        new ServerRemoteConsole()
                                .withProtocol("vnc")
                                .withType("novnc")
                                .withUrl("https://console.huaweicloud.test/novnc?token=xyz")
                )
        );
        HuaweiCloudEcsClient realAdapter = createRealEcsAdapterWithMockSdk(sdkMock);
        CloudEcsClient.RemoteConsoleOutcome realOutcome = realAdapter.getRemoteConsole("srv-uuid-real");
        assertThat(realOutcome.url()).isEqualTo("https://console.huaweicloud.test/novnc?token=xyz");
        assertThat(realOutcome.type()).isEqualTo("novnc");

        ArgumentCaptor<ShowServerRemoteConsoleRequest> captor = ArgumentCaptor.forClass(ShowServerRemoteConsoleRequest.class);
        verify(sdkMock).showServerRemoteConsole(captor.capture());
        assertThat(captor.getValue().getServerId()).isEqualTo("srv-uuid-real");
        assertThat(captor.getValue().getBody().getRemoteConsole().getProtocol())
                .isEqualTo(GetServerRemoteConsoleOption.ProtocolEnum.VNC);
        assertThat(captor.getValue().getBody().getRemoteConsole().getType())
                .isEqualTo(GetServerRemoteConsoleOption.TypeEnum.NOVNC);
    }

    @Test
    void connectivityProbesHandleMockSixServicesMissingCredsAndDiagnosticCategories() {
        CloudProperties props = new CloudProperties();
        props.setMode("mock");

        CloudConnectivityService mockConn = new CloudConnectivityService(
                props,
                new MockCloudEcsClient(props),
                new MockCloudEvsClient(),
                new MockCloudObsClient(props),
                new MockCloudNetworkClient(),
                new MockCloudCesClient(),
                new MockCloudCatalogClient(props)
        );
        CloudConnectivityVO mockResult = mockConn.checkConnectivity();
        assertThat(mockResult.getOverallStatus()).isEqualTo("UP");
        assertThat(mockResult.getServices()).hasSize(6);
        assertThat(mockResult.getServices())
                .extracting(CloudConnectivityVO.ServiceProbeVO::getServiceName)
                .containsExactly("ECS", "IMS", "EVS", "OBS", "VPC_EIP", "CES");
        assertThat(mockResult.getServices())
                .allMatch(s -> "UP".equals(s.getStatus()) && HuaweiCloudErrorTranslator.CAT_OK.equals(s.getDiagnosticCategory()));

        // huaweicloud mode with placeholder AK/SK
        props.setMode("huaweicloud");
        props.getHuaweicloud().setAk("your-ak-placeholder");
        props.getHuaweicloud().setSk("your-sk-secret");
        props.getHuaweicloud().setProjectId("replace-project-id");

        CloudConnectivityVO missingResult = mockConn.checkConnectivity();
        assertThat(missingResult.getOverallStatus()).isEqualTo("DOWN");
        assertThat(missingResult.getServices()).hasSize(6);
        assertThat(missingResult.getServices())
                .allMatch(s -> HuaweiCloudErrorTranslator.CAT_MISSING_CREDENTIALS.equals(s.getDiagnosticCategory()));
        assertThat(missingResult.toString()).doesNotContain("your-sk-secret").doesNotContain("your-ak-placeholder");

        // huaweicloud mode with real-shaped credentials + partial 401/403/404 SDK failures -> DEGRADED
        props.getHuaweicloud().setAk("TEST_AK_UNIT_0002");
        props.getHuaweicloud().setSk("TEST_SK_UNIT_0002");
        props.getHuaweicloud().setProjectId("0987654321abcdef");

        CloudEcsClient ecsProbe = mock(CloudEcsClient.class);
        CloudCatalogClient imsProbe = mock(CloudCatalogClient.class);
        CloudEvsClient evsProbe = mock(CloudEvsClient.class);
        CloudObsClient obsProbe = mock(CloudObsClient.class);
        CloudNetworkClient netProbe = mock(CloudNetworkClient.class);
        CloudCesClient cesProbe = mock(CloudCesClient.class);

        ServiceResponseException sre401 = mockSre(401, "APIGW.0301", "Invalid AK");
        ServiceResponseException sre403 = mockSre(403, "AccessDenied", "No permission");
        ServiceResponseException sre404 = mockSre(404, "ProjectNotFound", "Project/region mismatch");

        when(ecsProbe.probeConnectivity()).thenReturn("ECS ok");
        when(imsProbe.probeConnectivity()).thenThrow(sre401);
        when(evsProbe.probeConnectivity()).thenThrow(sre403);
        when(obsProbe.probeConnectivity()).thenThrow(sre404);
        when(netProbe.probeConnectivity()).thenReturn("VPC ok");
        when(cesProbe.probeConnectivity()).thenReturn("CES ok");

        CloudConnectivityService degradedSvc = new CloudConnectivityService(
                props, ecsProbe, evsProbe, obsProbe, netProbe, cesProbe, imsProbe);
        CloudConnectivityVO degraded = degradedSvc.checkConnectivity();
        assertThat(degraded.getOverallStatus()).isEqualTo("DEGRADED");
        assertThat(degraded.getServices().stream()
                .filter(s -> "IMS".equals(s.getServiceName())).findFirst().orElseThrow().getDiagnosticCategory())
                .isEqualTo(HuaweiCloudErrorTranslator.CAT_AUTH_FAILED);
        assertThat(degraded.getServices().stream()
                .filter(s -> "EVS".equals(s.getServiceName())).findFirst().orElseThrow().getDiagnosticCategory())
                .isEqualTo(HuaweiCloudErrorTranslator.CAT_IAM_PERMISSION_DENIED);
        assertThat(degraded.getServices().stream()
                .filter(s -> "OBS".equals(s.getServiceName())).findFirst().orElseThrow().getDiagnosticCategory())
                .isEqualTo(HuaweiCloudErrorTranslator.CAT_PROJECT_REGION_MISMATCH);
        assertThat(degraded.toString()).doesNotContain("TEST_SK_UNIT_0002").doesNotContain("TEST_AK_UNIT_0002");
    }

    @Test
    void cloudResourceSyncImportsWithForeignKeysAndIsIdempotentOnSecondRun() {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        CloudProperties props = new CloudProperties();
        props.setMode("mock");
        EcsCacheService cacheService = new EcsCacheService(stringRedisTemplate, om, new IaasProperties());

        // Stateful in-memory stores for the 8 resource mappers
        Map<String, CloudKeyPair> keyPairs = new ConcurrentHashMap<>();
        Map<String, CloudVpc> vpcs = new ConcurrentHashMap<>();
        Map<String, CloudSubnet> subnets = new ConcurrentHashMap<>();
        Map<String, CloudSecurityGroup> sgs = new ConcurrentHashMap<>();
        Map<String, CloudEcsInstance> ecsMap = new ConcurrentHashMap<>();
        Map<String, CloudEvsVolume> evsMap = new ConcurrentHashMap<>();
        Map<String, CloudEip> eips = new ConcurrentHashMap<>();
        Map<String, CloudObsBucket> buckets = new ConcurrentHashMap<>();
        AtomicLong seq = new AtomicLong(100);

        CloudKeyPairMapper kpMapper = mock(CloudKeyPairMapper.class);
        CloudVpcMapper vpcMapper = mock(CloudVpcMapper.class);
        CloudSubnetMapper subnetMapper = mock(CloudSubnetMapper.class);
        CloudSecurityGroupMapper sgMapper = mock(CloudSecurityGroupMapper.class);
        CloudEcsInstanceMapper ecsMapper = mock(CloudEcsInstanceMapper.class);
        CloudEvsVolumeMapper evsMapper = mock(CloudEvsVolumeMapper.class);
        CloudEipMapper eipMapper = mock(CloudEipMapper.class);
        CloudObsBucketMapper obsMapper = mock(CloudObsBucketMapper.class);

        when(kpMapper.selectOne(any())).thenAnswer(inv -> keyPairs.get("cloud-existing-key"));
        when(kpMapper.insert(any(CloudKeyPair.class))).thenAnswer(inv -> {
            CloudKeyPair e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            keyPairs.put(e.getCloudKeypairName(), e);
            return 1;
        });

        when(vpcMapper.selectOne(any())).thenAnswer(inv -> vpcs.get("cloud-vpc-existing-01"));
        when(vpcMapper.insert(any(CloudVpc.class))).thenAnswer(inv -> {
            CloudVpc e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            vpcs.put(e.getCloudVpcId(), e);
            return 1;
        });

        when(subnetMapper.selectOne(any())).thenAnswer(inv -> subnets.get("cloud-subnet-existing-01"));
        when(subnetMapper.insert(any(CloudSubnet.class))).thenAnswer(inv -> {
            CloudSubnet e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            subnets.put(e.getCloudSubnetId(), e);
            return 1;
        });

        when(sgMapper.selectOne(any())).thenAnswer(inv -> sgs.get("cloud-sg-existing-01"));
        when(sgMapper.insert(any(CloudSecurityGroup.class))).thenAnswer(inv -> {
            CloudSecurityGroup e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            sgs.put(e.getCloudSgId(), e);
            return 1;
        });

        when(ecsMapper.selectOne(any())).thenAnswer(inv -> ecsMap.get("cloud-ecs-existing-01"));
        when(ecsMapper.insert(any(CloudEcsInstance.class))).thenAnswer(inv -> {
            CloudEcsInstance e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            ecsMap.put(e.getCloudInstanceId(), e);
            return 1;
        });

        when(evsMapper.selectOne(any())).thenAnswer(inv -> evsMap.get("cloud-evs-existing-01"));
        when(evsMapper.insert(any(CloudEvsVolume.class))).thenAnswer(inv -> {
            CloudEvsVolume e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            evsMap.put(e.getCloudVolumeId(), e);
            return 1;
        });

        when(eipMapper.selectOne(any())).thenAnswer(inv -> eips.get("cloud-eip-existing-01"));
        when(eipMapper.insert(any(CloudEip.class))).thenAnswer(inv -> {
            CloudEip e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            eips.put(e.getCloudEipId(), e);
            return 1;
        });

        when(obsMapper.selectOne(any())).thenAnswer(inv -> buckets.get("cloud-existing-assets"));
        when(obsMapper.insert(any(CloudObsBucket.class))).thenAnswer(inv -> {
            CloudObsBucket e = inv.getArgument(0);
            e.setId(seq.incrementAndGet());
            buckets.put(e.getBucketName(), e);
            return 1;
        });

        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        when(sysUserMapper.selectById(1L)).thenReturn(admin);
        UserContextHolder.set(UserSession.builder().userId(1L).username("admin").roleCode("ADMIN").build());

        CloudResourceSyncService syncService = new CloudResourceSyncService(
                props,
                new MockCloudKeyPairClient(),
                new MockCloudNetworkClient(),
                new MockCloudEcsClient(props),
                new MockCloudEvsClient(),
                new MockCloudObsClient(props),
                kpMapper,
                vpcMapper,
                subnetMapper,
                sgMapper,
                ecsMapper,
                evsMapper,
                eipMapper,
                obsMapper,
                sysUserMapper,
                cacheService,
                om
        );

        // Unknown resource type -> 400
        CloudResourceSyncRequest badReq = new CloudResourceSyncRequest();
        badReq.setResourceTypes(List.of("INVALID_TYPE"));
        assertThatThrownBy(() -> syncService.syncCloudResources(badReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // First run: all 8 imported with resolved FKs
        CloudResourceSyncVO first = syncService.syncCloudResources(null);
        assertThat(first.getTotalDiscovered()).isEqualTo(8);
        assertThat(first.getTotalImported()).isEqualTo(8);
        assertThat(first.getTotalFailed()).isZero();

        CloudVpc syncedVpc = vpcs.get("cloud-vpc-existing-01");
        CloudSubnet syncedSubnet = subnets.get("cloud-subnet-existing-01");
        CloudSecurityGroup syncedSg = sgs.get("cloud-sg-existing-01");
        CloudKeyPair syncedKp = keyPairs.get("cloud-existing-key");
        CloudEcsInstance syncedEcs = ecsMap.get("cloud-ecs-existing-01");
        CloudEvsVolume syncedEvs = evsMap.get("cloud-evs-existing-01");
        CloudEip syncedEip = eips.get("cloud-eip-existing-01");

        assertThat(syncedSubnet.getVpcId()).isEqualTo(syncedVpc.getId());
        assertThat(syncedSg.getVpcId()).isEqualTo(syncedVpc.getId());
        assertThat(syncedEcs.getVpcId()).isEqualTo(syncedVpc.getId());
        assertThat(syncedEcs.getSubnetId()).isEqualTo(syncedSubnet.getId());
        assertThat(syncedEcs.getSecurityGroupId()).isEqualTo(syncedSg.getId());
        assertThat(syncedEcs.getKeypairId()).isEqualTo(syncedKp.getId());
        assertThat(syncedEvs.getAttachedEcsId()).isEqualTo(syncedEcs.getId());
        assertThat(syncedEip.getBoundEcsId()).isEqualTo(syncedEcs.getId());

        // Second run: zero new imports, all 8 skipped cleanly (idempotent)
        CloudResourceSyncVO second = syncService.syncCloudResources(new CloudResourceSyncRequest());
        assertThat(second.getTotalDiscovered()).isEqualTo(8);
        assertThat(second.getTotalImported()).isZero();
        assertThat(second.getTotalUpdated()).isZero();
        assertThat(second.getTotalSkipped()).isEqualTo(8);
        assertThat(second.getTotalFailed()).isZero();
    }

    private HuaweiCloudEcsClient createRealEcsAdapterWithMockSdk(EcsClient sdkMock) {
        try {
            var ctor = HuaweiCloudEcsClient.class.getDeclaredConstructor(CloudProperties.class, EcsClient.class);
            ctor.setAccessible(true);
            return ctor.newInstance(new CloudProperties(), sdkMock);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private ServiceResponseException mockSre(int status, String code, String msg) {
        ServiceResponseException ex = mock(ServiceResponseException.class);
        when(ex.getHttpStatusCode()).thenReturn(status);
        when(ex.getErrorCode()).thenReturn(code);
        when(ex.getErrorMsg()).thenReturn(msg);
        return ex;
    }
}
