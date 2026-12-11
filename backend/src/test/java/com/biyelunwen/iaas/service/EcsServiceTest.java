package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsAutoShutdownRequest;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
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
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EcsServiceTest {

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

    private EcsCacheService ecsCacheService;
    private EcsService ecsService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        IaasProperties iaasProperties = new IaasProperties();
        ecsCacheService = new EcsCacheService(stringRedisTemplate, objectMapper, iaasProperties);

        CloudProperties cloudProperties = new CloudProperties();
        ecsService = new EcsService(
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudEcsClient,
                asyncTaskService,
                ecsAsyncWorker,
                ecsCacheService,
                cloudProperties
        );

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void createInstanceWithinQuotaCreatesPendingTaskAndInheritsShutdownHour() {
        setUserSession(2L, "student01", "USER");

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEcsCount(3);
        quota.setMaxVcpu(8);
        quota.setMaxMemoryGb(16);
        quota.setDefaultAutoShutdownHour(22);

        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());
        when(cloudEcsInstanceMapper.insert(any(CloudEcsInstance.class))).thenAnswer(inv -> {
            CloudEcsInstance inst = inv.getArgument(0);
            inst.setId(101L);
            return 1;
        });

        CloudAsyncTask pendingTask = new CloudAsyncTask();
        pendingTask.setTaskId("task-abc123");
        pendingTask.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 101L, "CREATE")).thenReturn(pendingTask);

        EcsCreateRequest req = validCreateReq(2, 4);
        EcsCreateResponseVO resp = ecsService.createInstance(req);

        assertThat(resp.getTaskId()).isEqualTo("task-abc123");
        assertThat(resp.getInstanceId()).isEqualTo(101L);
        assertThat(resp.getStatus()).isEqualTo("PENDING");

        ArgumentCaptor<CloudEcsInstance> captor = ArgumentCaptor.forClass(CloudEcsInstance.class);
        verify(cloudEcsInstanceMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("CREATING");
        assertThat(captor.getValue().getAutoShutdownEnabled()).isEqualTo(1);
        assertThat(captor.getValue().getAutoShutdownHour()).isEqualTo(22);

        verify(ecsAsyncWorker).executeCreateEcs(eq("task-abc123"), eq(101L), any());
    }

    @Test
    void createInstanceExceedingQuotaThrows409WithoutCallingCloudClient() {
        setUserSession(2L, "student01", "USER");

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEcsCount(2);
        quota.setMaxVcpu(4);
        quota.setMaxMemoryGb(8);

        CloudEcsInstance existing = new CloudEcsInstance();
        existing.setId(10L);
        existing.setVcpu(2);
        existing.setMemoryGb(4);
        existing.setStatus("RUNNING");

        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(existing));

        // Exceeds vCPU (2 + 4 > 4)
        assertThatThrownBy(() -> ecsService.createInstance(validCreateReq(4, 2)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());

        // Exceeds memory (4 + 6 > 8)
        assertThatThrownBy(() -> ecsService.createInstance(validCreateReq(1, 6)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());

        // Exceeds count (2 + 1 > 2)
        quota.setMaxEcsCount(1);
        assertThatThrownBy(() -> ecsService.createInstance(validCreateReq(1, 1)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());

        verify(cloudEcsInstanceMapper, never()).insert(any(CloudEcsInstance.class));
        verifyNoInteractions(ecsAsyncWorker);
        verifyNoInteractions(cloudEcsClient);
    }

    @Test
    void ownershipIsolationRejectsOtherUserWith403AndAllowsAdmin() {
        CloudEcsInstance inst = new CloudEcsInstance();
        inst.setId(55L);
        inst.setUserId(1L);
        inst.setCloudInstanceId("mock-ecs-55");
        inst.setStatus("STOPPED");
        when(cloudEcsInstanceMapper.selectById(55L)).thenReturn(inst);

        // USER 2 accessing USER 1's ECS -> 403
        setUserSession(2L, "student01", "USER");
        assertThatThrownBy(() -> ecsService.getInstance(55L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
        assertThatThrownBy(() -> ecsService.startInstance(55L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        // ADMIN accessing USER 1's ECS -> succeeds
        setUserSession(99L, "admin", "ADMIN");
        EcsInstanceVO started = ecsService.startInstance(55L);
        assertThat(started.getStatus()).isEqualTo("RUNNING");
        verify(cloudEcsClient).startInstance("mock-ecs-55");
    }

    @Test
    void listInstancesUsesRedisCacheAndForceRefreshBypassesCache() throws Exception {
        setUserSession(2L, "student01", "USER");

        CloudEcsInstance inst = new CloudEcsInstance();
        inst.setId(1L);
        inst.setUserId(2L);
        inst.setInstanceName("web-node-1");
        inst.setStatus("RUNNING");

        Page<CloudEcsInstance> page = new Page<>(1, 10);
        page.setRecords(List.of(inst));
        page.setTotal(1);

        SysUser owner = new SysUser();
        owner.setId(2L);
        owner.setUsername("student01");

        when(cloudEcsInstanceMapper.selectPage(any(), any())).thenReturn(page);
        when(sysUserMapper.selectByIds(any())).thenReturn(List.of(owner));

        // Capture cached JSON written on first call
        final String[] cachedJsonHolder = new String[1];
        when(valueOperations.get(anyString())).thenAnswer(inv -> cachedJsonHolder[0]);
        org.mockito.Mockito.doAnswer(inv -> {
            cachedJsonHolder[0] = inv.getArgument(1);
            return null;
        }).when(valueOperations).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        // 1st call: DB hit -> Redis populated
        PageResult<EcsInstanceVO> first = ecsService.listInstances(1, 10, null, null, null, false);
        assertThat(first.getRecords()).hasSize(1);
        verify(cloudEcsInstanceMapper, times(1)).selectPage(any(), any());

        // 2nd call: Redis hit -> DB skipped
        PageResult<EcsInstanceVO> second = ecsService.listInstances(1, 10, null, null, null, false);
        assertThat(second.getRecords()).hasSize(1);
        verify(cloudEcsInstanceMapper, times(1)).selectPage(any(), any());

        // 3rd call with forceRefresh=true: bypasses Redis -> DB queried again
        ecsService.listInstances(1, 10, null, null, null, true);
        verify(cloudEcsInstanceMapper, times(2)).selectPage(any(), any());
    }

    @Test
    void illegalStateTransitionsThrow409() {
        setUserSession(2L, "student01", "USER");

        CloudEcsInstance running = new CloudEcsInstance();
        running.setId(1L);
        running.setUserId(2L);
        running.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(1L)).thenReturn(running);

        assertThatThrownBy(() -> ecsService.startInstance(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        CloudEcsInstance creating = new CloudEcsInstance();
        creating.setId(2L);
        creating.setUserId(2L);
        creating.setStatus("CREATING");
        when(cloudEcsInstanceMapper.selectById(2L)).thenReturn(creating);

        assertThatThrownBy(() -> ecsService.stopInstance(2L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);
        assertThatThrownBy(() -> ecsService.deleteInstance(2L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        CloudEcsInstance stopped = new CloudEcsInstance();
        stopped.setId(3L);
        stopped.setUserId(2L);
        stopped.setStatus("STOPPED");
        when(cloudEcsInstanceMapper.selectById(3L)).thenReturn(stopped);

        assertThatThrownBy(() -> ecsService.stopInstance(3L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);
    }

    @Test
    void updateAutoShutdownUpdatesHourAndEvictsCache() {
        setUserSession(2L, "student01", "USER");
        CloudEcsInstance running = new CloudEcsInstance();
        running.setId(1L);
        running.setUserId(2L);
        running.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(1L)).thenReturn(running);
        when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of("iaas:ecs:list:owner=2:p=1:s=10:k=:st="));

        EcsAutoShutdownRequest req = new EcsAutoShutdownRequest();
        req.setAutoShutdownEnabled(true);
        req.setAutoShutdownHour(23);

        EcsInstanceVO updated = ecsService.updateAutoShutdown(1L, req);
        assertThat(updated.getAutoShutdownEnabled()).isTrue();
        assertThat(updated.getAutoShutdownHour()).isEqualTo(23);
        verify(stringRedisTemplate).delete(Set.of("iaas:ecs:list:owner=2:p=1:s=10:k=:st="));
    }

    private void setUserSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }

    private EcsCreateRequest validCreateReq(int vcpu, int memGb) {
        EcsCreateRequest req = new EcsCreateRequest();
        req.setInstanceName("lab-ecs-01");
        req.setFlavorId("s6.large.2");
        req.setVcpu(vcpu);
        req.setMemoryGb(memGb);
        req.setImageId("ubuntu-22.04-server-amd64");
        req.setAdminPassword("LabPass@2026");
        return req;
    }
}
