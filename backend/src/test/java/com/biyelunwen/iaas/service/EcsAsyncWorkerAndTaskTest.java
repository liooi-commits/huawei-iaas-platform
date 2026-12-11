package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.mapper.CloudAsyncTaskMapper;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.AsyncTaskVO;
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

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EcsAsyncWorkerAndTaskTest {

    @Mock
    private CloudAsyncTaskMapper cloudAsyncTaskMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private Map<String, String> redisStore;
    private AsyncTaskService asyncTaskService;
    private EcsAsyncWorker ecsAsyncWorker;

    @BeforeEach
    void setUp() {
        redisStore = new ConcurrentHashMap<>();
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.get(anyString())).thenAnswer(inv -> redisStore.get(inv.getArgument(0)));
        lenient().doAnswer(inv -> {
            redisStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOperations).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of());

        CloudProperties cloudProperties = new CloudProperties();
        cloudProperties.getMock().setAsyncDelayMs(0L);
        MockCloudEcsClient mockCloudEcsClient = new MockCloudEcsClient(cloudProperties);

        EcsCacheService ecsCacheService = new EcsCacheService(stringRedisTemplate, objectMapper, new IaasProperties());
        asyncTaskService = new AsyncTaskService(cloudAsyncTaskMapper, ecsCacheService);
        ecsAsyncWorker = new EcsAsyncWorker(mockCloudEcsClient, cloudEcsInstanceMapper, asyncTaskService, ecsCacheService);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void asyncCreateTransitionsTaskAndInstanceToSuccessInDbAndRedis() {
        CloudEcsInstance instance = new CloudEcsInstance();
        instance.setId(10L);
        instance.setUserId(2L);
        instance.setStatus("CREATING");
        instance.setCloudInstanceId("pending-1");

        CloudAsyncTask task = new CloudAsyncTask();
        task.setId(1L);
        task.setTaskId("task-create-01");
        task.setUserId(2L);
        task.setResourceType("ECS");
        task.setResourceId(10L);
        task.setAction("CREATE");
        task.setStatus("PENDING");
        task.setProgress(10);

        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(task);
        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(instance);

        ecsAsyncWorker.executeCreateEcs(
                "task-create-01",
                10L,
                new CloudEcsClient.EcsCreateSpec("demo-ecs", "cn-north-4", "s6.small.1", "ubuntu", "Pass@1234", null, null)
        );

        assertThat(instance.getStatus()).isEqualTo("RUNNING");
        assertThat(instance.getCloudInstanceId()).startsWith("mock-ecs-");
        assertThat(instance.getPrivateIp()).startsWith("192.168.10.");
        assertThat(task.getStatus()).isEqualTo("SUCCESS");
        assertThat(task.getProgress()).isEqualTo(100);
        assertThat(redisStore).containsKey("iaas:task:task-create-01");
        assertThat(redisStore.get("iaas:task:task-create-01")).contains("\"status\":\"SUCCESS\"");

        // GET task hits Redis without needing DB query
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        AsyncTaskVO fetched = asyncTaskService.getTask("task-create-01");
        assertThat(fetched.getStatus()).isEqualTo("SUCCESS");
        verify(cloudAsyncTaskMapper, never()).selectById(any());
    }

    @Test
    void asyncCreateFailHookMarksInstanceErrorAndTaskFailed() {
        CloudEcsInstance instance = new CloudEcsInstance();
        instance.setId(11L);
        instance.setUserId(2L);
        instance.setStatus("CREATING");

        CloudAsyncTask task = new CloudAsyncTask();
        task.setId(2L);
        task.setTaskId("task-fail-01");
        task.setUserId(2L);
        task.setStatus("PENDING");

        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(task);
        when(cloudEcsInstanceMapper.selectById(11L)).thenReturn(instance);

        ecsAsyncWorker.executeCreateEcs(
                "task-fail-01",
                11L,
                new CloudEcsClient.EcsCreateSpec("test-fail-cloud", "cn-north-4", "s6.small.1", "ubuntu", "Pass@1234", null, null)
        );

        assertThat(instance.getStatus()).isEqualTo("ERROR");
        assertThat(task.getStatus()).isEqualTo("FAILED");
        assertThat(task.getErrorMsg()).contains("Simulated Huawei Cloud ECS API error");
        assertThat(redisStore.get("iaas:task:task-fail-01")).contains("\"status\":\"FAILED\"");
    }

    @Test
    void asyncDeleteRestoresPreviousStatusWhenCloudDeleteFails() {
        CloudEcsInstance instance = new CloudEcsInstance();
        instance.setId(12L);
        instance.setUserId(2L);
        instance.setStatus("DELETING");
        instance.setCloudInstanceId("mock-ecs-fail-cloud");

        CloudAsyncTask task = new CloudAsyncTask();
        task.setId(3L);
        task.setTaskId("task-del-fail");
        task.setUserId(2L);
        task.setStatus("PENDING");

        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(task);
        when(cloudEcsInstanceMapper.selectById(12L)).thenReturn(instance);

        ecsAsyncWorker.executeDeleteEcs("task-del-fail", 12L, "mock-ecs-fail-cloud", "STOPPED");

        assertThat(instance.getStatus()).isEqualTo("STOPPED");
        assertThat(task.getStatus()).isEqualTo("FAILED");
    }

    @Test
    void getTaskFromDbBackfillsRedisAndEnforcesOwnership() {
        CloudAsyncTask dbTask = new CloudAsyncTask();
        dbTask.setTaskId("task-db-01");
        dbTask.setUserId(1L);
        dbTask.setStatus("SUCCESS");
        dbTask.setProgress(100);
        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(dbTask);

        // USER 2 trying to read USER 1's task -> 403
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        assertThatThrownBy(() -> asyncTaskService.getTask("task-db-01"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        // ADMIN reads USER 1's task -> succeeds & backfills Redis
        redisStore.clear();
        UserContextHolder.set(UserSession.builder().userId(99L).username("admin").roleCode("ADMIN").build());
        AsyncTaskVO vo = asyncTaskService.getTask("task-db-01");
        assertThat(vo.getTaskId()).isEqualTo("task-db-01");
        assertThat(redisStore).containsKey("iaas:task:task-db-01");
    }
}
