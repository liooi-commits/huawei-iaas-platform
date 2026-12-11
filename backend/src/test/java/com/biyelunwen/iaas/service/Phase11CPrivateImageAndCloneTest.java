package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudPrivateImageClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.PrivateImageCreateRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudPrivateImage;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudPrivateImageMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.PrivateImageVO;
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

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase11CPrivateImageAndCloneTest {

    @Mock
    private CloudPrivateImageMapper cloudPrivateImageMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudPrivateImageClient cloudPrivateImageClient;
    @Mock
    private UserQuotaMapper userQuotaMapper;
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

    private PrivateImageService privateImageService;
    private EcsService ecsService;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new JavaTimeModule());
        EcsCacheService ecsCacheService = new EcsCacheService(stringRedisTemplate, om, new IaasProperties());
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of());

        privateImageService = new PrivateImageService(
                cloudPrivateImageMapper,
                cloudEcsInstanceMapper,
                sysUserMapper,
                cloudPrivateImageClient
        );

        ecsService = new EcsService(
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudEcsClient,
                asyncTaskService,
                ecsAsyncWorker,
                ecsCacheService,
                new CloudProperties(),
                null, null, null, null, null, null, null, null, null, null,
                om,
                null,
                null,
                cloudPrivateImageMapper
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }

    @Test
    void createPrivateImageRequiresStoppedEcsAndOwnershipAndPersistsMinDisk() {
        setSession(2L, "student01", "USER");

        CloudEcsInstance otherEcs = new CloudEcsInstance();
        otherEcs.setId(99L);
        otherEcs.setUserId(1L);
        otherEcs.setStatus("STOPPED");
        when(cloudEcsInstanceMapper.selectById(99L)).thenReturn(otherEcs);

        PrivateImageCreateRequest crossReq = new PrivateImageCreateRequest();
        crossReq.setEcsId(99L);
        crossReq.setName("stolen-image");
        assertThatThrownBy(() -> privateImageService.createPrivateImage(crossReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        CloudEcsInstance runningEcs = new CloudEcsInstance();
        runningEcs.setId(10L);
        runningEcs.setUserId(2L);
        runningEcs.setCloudInstanceId("mock-ecs-10");
        runningEcs.setInstanceName("app-node-10");
        runningEcs.setStatus("RUNNING");
        runningEcs.setSystemDiskGb(60);
        runningEcs.setImageId("ubuntu-22.04-server-amd64");
        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(runningEcs);

        PrivateImageCreateRequest runningReq = new PrivateImageCreateRequest();
        runningReq.setEcsId(10L);
        runningReq.setName("app-golden-v1");
        assertThatThrownBy(() -> privateImageService.createPrivateImage(runningReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(409);
                    assertThat(be.getMessage()).contains("关闭云主机");
                });
        verifyNoInteractions(cloudPrivateImageClient);

        // Stopped succeeds
        runningEcs.setStatus("STOPPED");
        runningReq.setDescription("Docker + Nginx configured");
        when(cloudPrivateImageClient.createImageFromEcs("mock-ecs-10", "app-golden-v1", "Docker + Nginx configured"))
                .thenReturn("mock-img-abcd1234");

        PrivateImageVO created = privateImageService.createPrivateImage(runningReq);
        assertThat(created.getCloudImageId()).isEqualTo("mock-img-abcd1234");
        assertThat(created.getMinDiskGb()).isEqualTo(60);
        assertThat(created.getOsType()).isEqualTo("Linux");
        assertThat(created.getStatus()).isEqualTo("ACTIVE");
        assertThat(created.getSourceEcsName()).isEqualTo("app-node-10");
        verify(cloudPrivateImageMapper).insert(any(CloudPrivateImage.class));
    }

    @Test
    void deletePrivateImageBlocksInFlightEcsAndCreatingStatusButAllowsHistoricalClones() {
        setSession(2L, "student01", "USER");

        CloudPrivateImage img = new CloudPrivateImage();
        img.setId(50L);
        img.setUserId(2L);
        img.setCloudImageId("mock-img-50");
        img.setName("golden-v1");
        img.setStatus("CREATING");
        when(cloudPrivateImageMapper.selectById(50L)).thenReturn(img);

        assertThatThrownBy(() -> privateImageService.deletePrivateImage(50L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        img.setStatus("ACTIVE");
        when(cloudEcsInstanceMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> privateImageService.deletePrivateImage(50L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(409);
                    assertThat(be.getMessage()).contains("在途");
                });
        verify(cloudPrivateImageClient, never()).deletePrivateImage(anyString());

        // Historical clones exist (in-flight count = 0) -> deletion allowed
        when(cloudEcsInstanceMapper.selectCount(any())).thenReturn(0L);
        privateImageService.deletePrivateImage(50L);
        verify(cloudPrivateImageClient).deletePrivateImage("mock-img-50");
        verify(cloudPrivateImageMapper).deleteById(50L);

        // Cross-user delete blocked 403
        img.setUserId(1L);
        assertThatThrownBy(() -> privateImageService.deletePrivateImage(50L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // ADMIN list enriches ownerUsername
        setSession(1L, "admin", "ADMIN");
        SysUser owner = new SysUser();
        owner.setId(1L);
        owner.setUsername("admin");
        when(cloudPrivateImageMapper.selectList(any())).thenReturn(List.of(img));
        when(sysUserMapper.selectByIds(any())).thenReturn(List.of(owner));

        List<PrivateImageVO> list = privateImageService.listPrivateImages();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getOwnerUsername()).isEqualTo("admin");
    }

    @Test
    void cloneCreateEcsWithPrivateImageEnforcesOwnershipAndMinDiskAndPassesCloudImageId() {
        setSession(2L, "student01", "USER");

        CloudPrivateImage otherImg = new CloudPrivateImage();
        otherImg.setId(77L);
        otherImg.setUserId(1L);
        otherImg.setCloudImageId("mock-img-77");
        otherImg.setMinDiskGb(40);
        otherImg.setStatus("ACTIVE");
        when(cloudPrivateImageMapper.selectById(77L)).thenReturn(otherImg);

        EcsCreateRequest crossReq = baseCreateReq(40);
        crossReq.setPrivateImageId(77L);
        assertThatThrownBy(() -> ecsService.createInstance(crossReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        CloudPrivateImage ownImg = new CloudPrivateImage();
        ownImg.setId(88L);
        ownImg.setUserId(2L);
        ownImg.setCloudImageId("mock-img-golden-88");
        ownImg.setName("golden-88");
        ownImg.setMinDiskGb(80);
        ownImg.setStatus("ACTIVE");
        when(cloudPrivateImageMapper.selectById(88L)).thenReturn(ownImg);

        // Too small disk (< 80 GB) -> 400
        EcsCreateRequest smallDiskReq = baseCreateReq(40);
        smallDiskReq.setPrivateImageId(88L);
        assertThatThrownBy(() -> ecsService.createInstance(smallDiskReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(400);
                    assertThat(be.getMessage()).contains("80 GB");
                });

        // Sufficient disk (>= 80 GB) -> clones with mock-img-golden-88
        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEcsCount(5);
        quota.setMaxVcpu(16);
        quota.setMaxMemoryGb(32);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());

        CloudAsyncTask pending = new CloudAsyncTask();
        pending.setTaskId("task-clone-1");
        pending.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", null, "CREATE")).thenReturn(pending);

        EcsCreateRequest validCloneReq = baseCreateReq(80);
        validCloneReq.setPrivateImageId(88L);
        EcsCreateResponseVO resp = ecsService.createInstance(validCloneReq);
        assertThat(resp.getTaskId()).isEqualTo("task-clone-1");

        ArgumentCaptor<CloudEcsInstance> ecsCaptor = ArgumentCaptor.forClass(CloudEcsInstance.class);
        verify(cloudEcsInstanceMapper).insert(ecsCaptor.capture());
        assertThat(ecsCaptor.getValue().getImageId()).isEqualTo("mock-img-golden-88");
        assertThat(ecsCaptor.getValue().getSystemDiskGb()).isEqualTo(80);

        ArgumentCaptor<CloudEcsClient.EcsCreateSpec> specCaptor =
                ArgumentCaptor.forClass(CloudEcsClient.EcsCreateSpec.class);
        verify(ecsAsyncWorker).executeCreateEcs(eq("task-clone-1"), any(), specCaptor.capture());
        assertThat(specCaptor.getValue().imageId()).isEqualTo("mock-img-golden-88");
    }

    private EcsCreateRequest baseCreateReq(int diskGb) {
        EcsCreateRequest req = new EcsCreateRequest();
        req.setInstanceName("clone-node-01");
        req.setFlavorId("s6.large.2");
        req.setVcpu(2);
        req.setMemoryGb(4);
        req.setSystemDiskGb(diskGb);
        req.setAuthType("PASSWORD");
        req.setAdminPassword("ClonePass@2026");
        return req;
    }
}
