package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.cloud.MockCloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.EcsDeletionProtectionRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudAsyncTaskMapper;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EcsConnectGuideVO;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EcsPhase7AEnhancementsTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private UserQuotaMapper userQuotaMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudEcsClient cloudEcsClient;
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
    private CloudAsyncTaskMapper cloudAsyncTaskMapper;

    private MockCloudNetworkClient mockCloudNetworkClient;
    private EcsCacheService ecsCacheService;
    private EcsService ecsService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        ecsCacheService = new EcsCacheService(stringRedisTemplate, objectMapper, new IaasProperties());
        CloudProperties cloudProperties = new CloudProperties();
        cloudProperties.getMock().setAsyncDelayMs(0L);
        mockCloudNetworkClient = new MockCloudNetworkClient();

        ecsService = new EcsService(
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudEcsClient,
                asyncTaskService,
                ecsAsyncWorker,
                ecsCacheService,
                cloudProperties,
                cloudKeyPairMapper,
                cloudVpcMapper,
                cloudSubnetMapper,
                cloudSecurityGroupMapper,
                cloudSecurityGroupRuleMapper,
                cloudEipMapper,
                mockCloudNetworkClient
        );

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void createInstanceWithKeyPairUserDataTemplateAndDeletionProtection() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudKeyPair keyPair = new CloudKeyPair();
        keyPair.setId(5L);
        keyPair.setUserId(2L);
        keyPair.setName("lab-rsa");
        keyPair.setCloudKeypairName("iaas-u2-lab-rsa");
        when(cloudKeyPairMapper.selectById(5L)).thenReturn(keyPair);

        CloudVpc vpc = new CloudVpc();
        vpc.setId(10L);
        vpc.setUserId(2L);
        vpc.setCloudVpcId("mock-vpc-10");
        when(cloudVpcMapper.selectById(10L)).thenReturn(vpc);

        CloudSubnet subnet = new CloudSubnet();
        subnet.setId(11L);
        subnet.setUserId(2L);
        subnet.setVpcId(10L);
        subnet.setCloudSubnetId("mock-subnet-11");
        when(cloudSubnetMapper.selectById(11L)).thenReturn(subnet);

        CloudSecurityGroup sg = new CloudSecurityGroup();
        sg.setId(12L);
        sg.setUserId(2L);
        sg.setCloudSgId("mock-sg-12");
        when(cloudSecurityGroupMapper.selectById(12L)).thenReturn(sg);

        UserQuota quota = defaultQuota(2L);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());
        when(cloudEcsInstanceMapper.insert(any(CloudEcsInstance.class))).thenAnswer(inv -> {
            CloudEcsInstance inst = inv.getArgument(0);
            inst.setId(201L);
            return 1;
        });

        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId("task-7a-01");
        task.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 201L, "CREATE")).thenReturn(task);

        EcsCreateRequest req = new EcsCreateRequest();
        req.setInstanceName("web-keypair-01");
        req.setFlavorId("s6.small.1");
        req.setImageId("ubuntu-22.04-server-amd64");
        req.setAuthType("KEYPAIR");
        req.setKeypairId(5L);
        req.setVpcId(10L);
        req.setSubnetId(11L);
        req.setSecurityGroupId(12L);
        req.setDeletionProtection(true);
        req.setUserDataTemplate("nginx-demo");

        EcsCreateResponseVO resp = ecsService.createInstance(req);
        assertThat(resp.getInstanceId()).isEqualTo(201L);

        ArgumentCaptor<CloudEcsInstance> ecsCaptor = ArgumentCaptor.forClass(CloudEcsInstance.class);
        verify(cloudEcsInstanceMapper).insert(ecsCaptor.capture());
        CloudEcsInstance inserted = ecsCaptor.getValue();
        assertThat(inserted.getAuthType()).isEqualTo("KEYPAIR");
        assertThat(inserted.getKeypairId()).isEqualTo(5L);
        assertThat(inserted.getKeypairName()).isEqualTo("lab-rsa");
        assertThat(inserted.getVpcId()).isEqualTo(10L);
        assertThat(inserted.getSubnetId()).isEqualTo(11L);
        assertThat(inserted.getSecurityGroupId()).isEqualTo(12L);
        assertThat(inserted.getDeletionProtection()).isTrue();
        assertThat(inserted.getUserDataTemplate()).isEqualTo("nginx-demo");
        assertThat(inserted.getUserData()).contains("nginx");

        ArgumentCaptor<CloudEcsClient.EcsCreateSpec> specCaptor = ArgumentCaptor.forClass(CloudEcsClient.EcsCreateSpec.class);
        verify(ecsAsyncWorker).executeCreateEcs(eq("task-7a-01"), eq(201L), specCaptor.capture());
        CloudEcsClient.EcsCreateSpec spec = specCaptor.getValue();
        assertThat(spec.keypairCloudName()).isEqualTo("iaas-u2-lab-rsa");
        assertThat(spec.adminPassword()).isNull();
        assertThat(spec.vpcCloudId()).isEqualTo("mock-vpc-10");
        assertThat(spec.subnetCloudId()).isEqualTo("mock-subnet-11");
        assertThat(spec.securityGroupCloudId()).isEqualTo("mock-sg-12");
        String decodedUserData = new String(Base64.getDecoder().decode(spec.userDataBase64()), StandardCharsets.UTF_8);
        assertThat(decodedUserData).contains("nginx");
    }

    @Test
    void subnetVpcMismatchThrows400AndAllocateEipRespectsQuota() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudSubnet subnet = new CloudSubnet();
        subnet.setId(11L);
        subnet.setUserId(2L);
        subnet.setVpcId(99L);
        when(cloudSubnetMapper.selectById(11L)).thenReturn(subnet);

        EcsCreateRequest mismatchReq = new EcsCreateRequest();
        mismatchReq.setInstanceName("bad-net");
        mismatchReq.setFlavorId("s6.small.1");
        mismatchReq.setImageId("ubuntu-22.04-server-amd64");
        mismatchReq.setAdminPassword("Password@123");
        mismatchReq.setVpcId(10L);
        mismatchReq.setSubnetId(11L);

        assertThatThrownBy(() -> ecsService.createInstance(mismatchReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        UserQuota quota = defaultQuota(2L);
        quota.setMaxEipCount(1);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());
        when(cloudEipMapper.selectCount(any())).thenReturn(1L);

        EcsCreateRequest eipFullReq = new EcsCreateRequest();
        eipFullReq.setInstanceName("eip-over-quota");
        eipFullReq.setFlavorId("s6.small.1");
        eipFullReq.setImageId("ubuntu-22.04-server-amd64");
        eipFullReq.setAdminPassword("Password@123");
        eipFullReq.setAllocateEip(true);

        assertThatThrownBy(() -> ecsService.createInstance(eipFullReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());
        verifyNoInteractions(ecsAsyncWorker);
    }

    @Test
    void asyncWorkerAutoAllocatesAndBindsEipAfterRunning() {
        CloudEcsInstance instance = new CloudEcsInstance();
        instance.setId(55L);
        instance.setUserId(2L);
        instance.setStatus("CREATING");
        instance.setCloudInstanceId("pending-55");

        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId("task-eip-55");
        task.setUserId(2L);

        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(task);
        when(cloudEcsInstanceMapper.selectById(55L)).thenReturn(instance);
        lenient().doNothing().when(valueOperations).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        CloudProperties props = new CloudProperties();
        props.getMock().setAsyncDelayMs(0L);
        EcsAsyncWorker realWorker = new EcsAsyncWorker(
                new MockCloudEcsClient(props),
                cloudEcsInstanceMapper,
                new AsyncTaskService(cloudAsyncTaskMapper, ecsCacheService),
                ecsCacheService,
                cloudEipMapper,
                mockCloudNetworkClient
        );

        CloudEcsClient.EcsCreateSpec spec = new CloudEcsClient.EcsCreateSpec(
                "ecs-auto-eip", "cn-north-4", "s6.small.1", "ubuntu",
                null, "mock-vpc-1", "mock-sub-1", 40, "GPSSD",
                "iaas-u2-key", "mock-sg-1", null, "KEYPAIR", true, 10
        );
        realWorker.executeCreateEcs("task-eip-55", 55L, spec);

        assertThat(instance.getStatus()).isEqualTo("RUNNING");
        assertThat(instance.getPublicIp()).isNotBlank();

        ArgumentCaptor<CloudEip> eipCaptor = ArgumentCaptor.forClass(CloudEip.class);
        verify(cloudEipMapper).insert(eipCaptor.capture());
        assertThat(eipCaptor.getValue().getStatus()).isEqualTo("BOUND");
        assertThat(eipCaptor.getValue().getBoundEcsId()).isEqualTo(55L);
        assertThat(eipCaptor.getValue().getBandwidthMbps()).isEqualTo(10);
    }

    @Test
    void deletionProtectionBlocksDeleteUntilDisabled() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance instance = new CloudEcsInstance();
        instance.setId(77L);
        instance.setUserId(2L);
        instance.setInstanceName("protected-vm");
        instance.setCloudInstanceId("mock-ecs-77");
        instance.setStatus("RUNNING");
        instance.setDeletionProtection(true);
        when(cloudEcsInstanceMapper.selectById(77L)).thenReturn(instance);

        assertThatThrownBy(() -> ecsService.deleteInstance(77L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CONFLICT.getCode());
        verify(ecsAsyncWorker, never()).executeDeleteEcs(any(), any(), any(), any());

        EcsDeletionProtectionRequest toggleReq = new EcsDeletionProtectionRequest();
        toggleReq.setEnabled(false);
        var updated = ecsService.updateDeletionProtection(77L, toggleReq);
        assertThat(updated.getDeletionProtection()).isFalse();

        CloudAsyncTask delTask = new CloudAsyncTask();
        delTask.setTaskId("task-del-77");
        delTask.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 77L, "DELETE")).thenReturn(delTask);

        EcsCreateResponseVO delResp = ecsService.deleteInstance(77L);
        assertThat(delResp.getTaskId()).isEqualTo("task-del-77");
        verify(ecsAsyncWorker).executeDeleteEcs("task-del-77", 77L, "mock-ecs-77", "RUNNING");
    }

    @Test
    void connectGuideEvaluatesReadyAndDiagnosticFailureStates() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(88L);
        ecs.setUserId(2L);
        ecs.setInstanceName("ssh-demo");
        ecs.setStatus("RUNNING");
        ecs.setAuthType("KEYPAIR");
        ecs.setKeypairName("my-lab");
        ecs.setPublicIp("121.36.88.10");
        ecs.setPrivateIp("10.0.1.15");
        ecs.setSecurityGroupId(30L);
        when(cloudEcsInstanceMapper.selectById(88L)).thenReturn(ecs);

        CloudSecurityGroupRule sshRule = new CloudSecurityGroupRule();
        sshRule.setDirection("INGRESS");
        sshRule.setAction("allow");
        sshRule.setProtocol("TCP");
        sshRule.setPortRange("22");
        when(cloudSecurityGroupRuleMapper.selectList(any())).thenReturn(List.of(sshRule));

        EcsConnectGuideVO readyGuide = ecsService.getConnectGuide(88L);
        assertThat(readyGuide.isReady()).isTrue();
        assertThat(readyGuide.getSshCommand()).isEqualTo("chmod 400 my-lab.pem && ssh -i my-lab.pem root@121.36.88.10");
        assertThat(readyGuide.getChecks()).allMatch(EcsConnectGuideVO.CheckItem::isPassed);

        // Now simulate missing public IP and blocked port 22
        ecs.setPublicIp(null);
        when(cloudEipMapper.selectOne(any())).thenReturn(null);
        CloudSecurityGroupRule httpOnly = new CloudSecurityGroupRule();
        httpOnly.setDirection("INGRESS");
        httpOnly.setAction("allow");
        httpOnly.setProtocol("TCP");
        httpOnly.setPortRange("80");
        when(cloudSecurityGroupRuleMapper.selectList(any())).thenReturn(List.of(httpOnly));

        EcsConnectGuideVO unreadyGuide = ecsService.getConnectGuide(88L);
        assertThat(unreadyGuide.isReady()).isFalse();
        assertThat(unreadyGuide.getSshCommand()).contains("<EIP_公网IP>");
        assertThat(unreadyGuide.getChecks())
                .anyMatch(c -> "PUBLIC_IP_BOUND".equals(c.getCode()) && !c.isPassed())
                .anyMatch(c -> "SSH_PORT_OPEN".equals(c.getCode()) && !c.isPassed());
    }

    private UserQuota defaultQuota(Long userId) {
        UserQuota quota = new UserQuota();
        quota.setUserId(userId);
        quota.setMaxEcsCount(5);
        quota.setMaxVcpu(16);
        quota.setMaxMemoryGb(32);
        quota.setMaxEipCount(3);
        quota.setDefaultAutoShutdownHour(22);
        return quota;
    }
}
