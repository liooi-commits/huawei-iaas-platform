package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.EipAllocateRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuotaRaceAndCompensationTest {

    @Mock
    private CloudEipMapper cloudEipMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private UserQuotaMapper userQuotaMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudNetworkClient cloudNetworkClient;
    @Mock
    private EcsCacheService ecsCacheService;
    @Mock
    private CloudEcsClient cloudEcsClient;
    @Mock
    private AsyncTaskService asyncTaskService;

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void concurrentEipAllocateAndAutoEcsEipCannotExceedQuota() throws Exception {
        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEipCount(1);
        lenient().when(userQuotaMapper.selectOne(any())).thenReturn(quota);

        CopyOnWriteArrayList<CloudEip> storedEips = new CopyOnWriteArrayList<>();
        AtomicInteger cloudAllocatedCount = new AtomicInteger(0);

        when(cloudEipMapper.selectCount(any())).thenAnswer(inv -> (long) storedEips.size());
        when(cloudEipMapper.insert(any(CloudEip.class))).thenAnswer(inv -> {
            CloudEip eip = inv.getArgument(0);
            eip.setId((long) (storedEips.size() + 1));
            storedEips.add(eip);
            return 1;
        });

        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(55L);
        ecs.setUserId(2L);
        ecs.setCloudInstanceId("mock-ecs-55");
        ecs.setStatus("CREATING");
        when(cloudEcsInstanceMapper.selectById(55L)).thenReturn(ecs);
        when(cloudEcsClient.createInstance(any())).thenReturn(
                new CloudEcsClient.EcsCreateOutcome("mock-ecs-55", "job-55", "192.168.10.55", "RUNNING")
        );

        when(cloudNetworkClient.allocateEip(anyInt(), anyString(), anyString())).thenAnswer(inv -> {
            Thread.sleep(40);
            int seq = cloudAllocatedCount.incrementAndGet();
            return new CloudNetworkClient.EipAllocateOutcome("mock-eip-" + seq, "121.36.0." + seq);
        });

        UserQuotaLockManager lockManager = new UserQuotaLockManager();
        EipService eipService = new EipService(
                cloudEipMapper, cloudEcsInstanceMapper, userQuotaMapper,
                sysUserMapper, cloudNetworkClient, ecsCacheService, new CloudProperties(), lockManager
        );
        EcsAsyncWorker worker = new EcsAsyncWorker(
                cloudEcsClient, cloudEcsInstanceMapper, asyncTaskService,
                ecsCacheService, cloudEipMapper, cloudNetworkClient, userQuotaMapper, lockManager
        );

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
                ready.countDown();
                start.await();
                try {
                    EipAllocateRequest req = new EipAllocateRequest();
                    req.setBandwidthMbps(5);
                    eipService.allocateEip(req);
                } catch (Exception ignored) {
                } finally {
                    UserContextHolder.clear();
                }
                return null;
            });

            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                CloudEcsClient.EcsCreateSpec spec = new CloudEcsClient.EcsCreateSpec(
                        "ecs-auto-eip", "cn-north-4", "s6.medium.2", "ubuntu-22.04",
                        "Pass@123456", null, null, 40, "SAS",
                        null, null, null, "PASSWORD", true, 5, null, null
                );
                worker.executeCreateEcs("task-race-1", 55L, spec);
                return null;
            });

            assertThat(ready.await(3, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            f1.get(5, TimeUnit.SECONDS);
            f2.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(storedEips).hasSizeLessThanOrEqualTo(1);
        assertThat(cloudAllocatedCount.get()).isLessThanOrEqualTo(1);
    }

    @Test
    void autoAllocateEipCompensatesByReleasingWhenBindOrPersistFails() {
        CloudEcsInstance ecs1 = new CloudEcsInstance();
        ecs1.setId(61L);
        ecs1.setUserId(2L);
        ecs1.setCloudInstanceId("mock-ecs-61");
        ecs1.setStatus("CREATING");

        when(cloudEcsInstanceMapper.selectById(61L)).thenReturn(ecs1);
        when(cloudEcsClient.createInstance(any())).thenReturn(
                new CloudEcsClient.EcsCreateOutcome("mock-ecs-61", "job-61", "192.168.10.61", "RUNNING")
        );
        when(cloudNetworkClient.allocateEip(anyInt(), anyString(), anyString()))
                .thenReturn(new CloudNetworkClient.EipAllocateOutcome("eip-leak-1", "121.36.1.1"));
        doThrow(new RuntimeException("bind failed")).when(cloudNetworkClient).bindEip("eip-leak-1", "mock-ecs-61");

        EcsAsyncWorker worker = new EcsAsyncWorker(
                cloudEcsClient, cloudEcsInstanceMapper, asyncTaskService,
                ecsCacheService, cloudEipMapper, cloudNetworkClient
        );
        CloudEcsClient.EcsCreateSpec spec = new CloudEcsClient.EcsCreateSpec(
                "ecs-fail-bind", "cn-north-4", "s6.medium.2", "ubuntu-22.04",
                "Pass@123456", null, null, 40, "SAS",
                null, null, null, "PASSWORD", true, 5, null, null
        );
        worker.executeCreateEcs("task-comp-1", 61L, spec);

        verify(cloudNetworkClient).releaseEip("eip-leak-1");

        // Case 2: bind succeeded but DB insert fails -> unbind + release
        when(cloudNetworkClient.allocateEip(anyInt(), anyString(), anyString()))
                .thenReturn(new CloudNetworkClient.EipAllocateOutcome("eip-leak-2", "121.36.1.2"));
        doAnswer(inv -> null).when(cloudNetworkClient).bindEip("eip-leak-2", "mock-ecs-61");
        doThrow(new RuntimeException("db insert failed")).when(cloudEipMapper).insert(any(CloudEip.class));

        worker.executeCreateEcs("task-comp-2", 61L, spec);

        verify(cloudNetworkClient).unbindEip("eip-leak-2");
        verify(cloudNetworkClient).releaseEip("eip-leak-2");
    }

    @Test
    void createInstanceDefersAsyncWorkerUntilTransactionCommitsAndSkipsOnFailure() {
        EcsAsyncWorker workerMock = mock(EcsAsyncWorker.class);
        EcsService ecsService = new EcsService(
                cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper,
                cloudEcsClient, asyncTaskService, workerMock, ecsCacheService, new CloudProperties()
        );

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEcsCount(5);
        quota.setMaxVcpu(16);
        quota.setMaxMemoryGb(32);
        quota.setDefaultAutoShutdownHour(2);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());
        when(cloudEcsInstanceMapper.insert(any(CloudEcsInstance.class))).thenAnswer(inv -> {
            CloudEcsInstance inst = inv.getArgument(0);
            inst.setId(88L);
            return 1;
        });
        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId("task-tx-88");
        task.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 88L, "CREATE")).thenReturn(task);

        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        EcsCreateRequest req = new EcsCreateRequest();
        req.setInstanceName("tx-ecs-01");
        req.setVcpu(2);
        req.setMemoryGb(4);
        req.setSystemDiskGb(40);
        req.setSystemDiskType("SAS");
        req.setImageId("ubuntu-22.04");
        req.setAuthType("PASSWORD");
        req.setAdminPassword("Pass@123456");

        TransactionSynchronizationManager.initSynchronization();
        try {
            ecsService.createInstance(req);
            // 提交前严禁触发异步 Worker
            verify(workerMock, never()).executeCreateEcs(anyString(), any(), any());

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            syncs.forEach(TransactionSynchronization::afterCommit);

            verify(workerMock, times(1)).executeCreateEcs(anyString(), any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        // 若任务入库失败，Worker 绝不能被触发
        when(asyncTaskService.createPendingTask(any(), anyString(), any(), anyString()))
                .thenThrow(new RuntimeException("task insert error"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> ecsService.createInstance(req))
                    .isInstanceOf(RuntimeException.class);
            verify(workerMock, times(1)).executeCreateEcs(anyString(), any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
