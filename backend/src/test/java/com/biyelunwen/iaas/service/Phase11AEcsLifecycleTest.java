package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudPricingClient.PriceQuoteResult;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsChangeOsRequest;
import com.biyelunwen.iaas.dto.EcsRebootRequest;
import com.biyelunwen.iaas.dto.EcsReinstallOsRequest;
import com.biyelunwen.iaas.dto.EcsResetPasswordRequest;
import com.biyelunwen.iaas.dto.EcsResizeRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudAsyncTaskMapper;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorOptionVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorsVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;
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
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase11AEcsLifecycleTest {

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
    private CloudKeyPairMapper cloudKeyPairMapper;
    @Mock
    private CloudCatalogService cloudCatalogService;
    @Mock
    private CloudPricingService cloudPricingService;
    @Mock
    private CloudAsyncTaskMapper cloudAsyncTaskMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private EcsCacheService ecsCacheService;
    private EcsService ecsService;
    private EcsAsyncWorker realWorker;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new JavaTimeModule());
        ecsCacheService = new EcsCacheService(stringRedisTemplate, om, new IaasProperties());
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of());

        CloudProperties props = new CloudProperties();
        props.getMock().setAsyncDelayMs(0L);

        ecsService = new EcsService(
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudEcsClient,
                asyncTaskService,
                ecsAsyncWorker,
                ecsCacheService,
                props,
                cloudKeyPairMapper,
                null, null, null, null, null, null, null, null, null,
                om,
                cloudCatalogService,
                cloudPricingService
        );

        AsyncTaskService realTaskService = new AsyncTaskService(cloudAsyncTaskMapper, ecsCacheService);
        realWorker = new EcsAsyncWorker(new MockCloudEcsClient(props), cloudEcsInstanceMapper, realTaskService, ecsCacheService);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    private void setUser(Long userId, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username("user-" + userId)
                .roleCode(roleCode)
                .build());
    }

    private CloudEcsInstance stoppedInstance(Long id, Long userId, String flavorId, int vcpu, int memGb) {
        CloudEcsInstance inst = new CloudEcsInstance();
        inst.setId(id);
        inst.setUserId(userId);
        inst.setCloudInstanceId("mock-ecs-" + id);
        inst.setInstanceName("node-" + id);
        inst.setFlavorId(flavorId);
        inst.setVcpu(vcpu);
        inst.setMemoryGb(memGb);
        inst.setSystemDiskGb(40);
        inst.setImageId("ubuntu-22.04-server-amd64");
        inst.setAuthType("PASSWORD");
        inst.setStatus("STOPPED");
        return inst;
    }

    @Test
    void getResizeFlavorsCalculatesBssCostDiffAndQuotaFlags() {
        setUser(2L, "USER");
        CloudEcsInstance inst = stoppedInstance(1L, 2L, "s6.small.1", 1, 1);
        when(cloudEcsInstanceMapper.selectById(1L)).thenReturn(inst);
        when(cloudEcsClient.listResizeFlavors("mock-ecs-1", "s6.small.1")).thenReturn(List.of(
                new CloudEcsClient.ResizeFlavorCandidate("s6.small.1", "s6.small.1", 1, 1, false),
                new CloudEcsClient.ResizeFlavorCandidate("s6.large.2", "s6.large.2", 2, 4, false),
                new CloudEcsClient.ResizeFlavorCandidate("c6.2xlarge.2", "c6.2xlarge.2", 8, 16, false)
        ));

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxVcpu(4);
        quota.setMaxMemoryGb(8);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(inst));

        when(cloudPricingService.quoteEcsComputeHourly("s6.small.1", 1, 1))
                .thenReturn(PriceQuoteResult.huaweicloudBss(new BigDecimal("0.0800"), "BSS 1c1g"));
        when(cloudPricingService.quoteEcsComputeHourly("s6.large.2", 2, 4))
                .thenReturn(PriceQuoteResult.huaweicloudBss(new BigDecimal("0.2800"), "BSS 2c4g"));
        when(cloudPricingService.quoteEcsComputeHourly("c6.2xlarge.2", 8, 16))
                .thenReturn(PriceQuoteResult.huaweicloudBss(new BigDecimal("1.1600"), "BSS 8c16g"));

        EcsResizeFlavorsVO result = ecsService.getResizeFlavors(1L);
        assertThat(result.getPricingSource()).isEqualTo("HUAWEICLOUD_BSS");
        assertThat(result.getCurrentHourlyPrice()).isEqualByComparingTo("0.0800");
        assertThat(result.getCurrentMonthlyPrice()).isEqualByComparingTo("57.60");
        assertThat(result.getFlavors()).hasSize(3);

        EcsResizeFlavorOptionVO small = result.getFlavors().get(0);
        assertThat(small.getCurrent()).isTrue();
        assertThat(small.getHourlyDiff()).isEqualByComparingTo("0.0000");

        EcsResizeFlavorOptionVO large = result.getFlavors().get(1);
        assertThat(large.getQuotaAllowed()).isTrue();
        assertThat(large.getHourlyDiff()).isEqualByComparingTo("0.2000");
        assertThat(large.getMonthlyDiff()).isEqualByComparingTo("144.00");

        EcsResizeFlavorOptionVO xlarge = result.getFlavors().get(2);
        assertThat(xlarge.getQuotaAllowed()).isFalse();
        assertThat(xlarge.getQuotaReason()).contains("vCPU");
    }

    @Test
    void resizeInstanceValidatesStateQuotaAndDispatchesAsyncTask() {
        setUser(2L, "USER");
        CloudEcsInstance running = stoppedInstance(1L, 2L, "s6.small.1", 1, 1);
        running.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(1L)).thenReturn(running);

        EcsResizeRequest req = new EcsResizeRequest();
        req.setTargetFlavorId("s6.large.2");

        assertThatThrownBy(() -> ecsService.resizeInstance(1L, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        CloudEcsInstance stopped = stoppedInstance(2L, 2L, "s6.small.1", 1, 1);
        when(cloudEcsInstanceMapper.selectById(2L)).thenReturn(stopped);
        when(cloudEcsClient.listResizeFlavors("mock-ecs-2", "s6.small.1")).thenReturn(List.of(
                new CloudEcsClient.ResizeFlavorCandidate("s6.large.2", "s6.large.2", 2, 4, false),
                new CloudEcsClient.ResizeFlavorCandidate("c6.2xlarge.2", "c6.2xlarge.2", 8, 16, false)
        ));

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxVcpu(4);
        quota.setMaxMemoryGb(8);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(stopped));

        EcsResizeRequest overQuota = new EcsResizeRequest();
        overQuota.setTargetFlavorId("c6.2xlarge.2");
        assertThatThrownBy(() -> ecsService.resizeInstance(2L, overQuota))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());

        CloudAsyncTask pending = new CloudAsyncTask();
        pending.setTaskId("task-resize-1");
        pending.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 2L, "RESIZE")).thenReturn(pending);

        EcsCreateResponseVO resp = ecsService.resizeInstance(2L, req);
        assertThat(resp.getTaskId()).isEqualTo("task-resize-1");
        assertThat(stopped.getStatus()).isEqualTo("RESIZING");
        verify(ecsAsyncWorker).executeResizeEcs(
                eq("task-resize-1"), eq(2L), eq("mock-ecs-2"),
                eq("s6.large.2"), eq(2), eq(4), eq(null), eq("STOPPED")
        );
    }

    @Test
    void rebootSupportsSoftAndHardAndRejectsInvalidTypeOrStoppedInstance() {
        setUser(2L, "USER");
        CloudEcsInstance stopped = stoppedInstance(3L, 2L, "s6.small.1", 1, 1);
        when(cloudEcsInstanceMapper.selectById(3L)).thenReturn(stopped);

        assertThatThrownBy(() -> ecsService.rebootInstance(3L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        CloudEcsInstance running = stoppedInstance(4L, 2L, "s6.small.1", 1, 1);
        running.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(4L)).thenReturn(running);

        EcsRebootRequest badType = new EcsRebootRequest();
        badType.setType("POWER_CYCLE");
        assertThatThrownBy(() -> ecsService.rebootInstance(4L, badType))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId("task-reboot-1");
        task.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 4L, "REBOOT")).thenReturn(task);

        EcsRebootRequest hard = new EcsRebootRequest();
        hard.setType("HARD");
        EcsCreateResponseVO resp = ecsService.rebootInstance(4L, hard);
        assertThat(resp.getTaskId()).isEqualTo("task-reboot-1");
        assertThat(running.getStatus()).isEqualTo("REBOOTING");
        verify(ecsAsyncWorker).executeRebootEcs("task-reboot-1", 4L, "mock-ecs-4", "HARD", "RUNNING");
    }

    @Test
    void resetPasswordRequiresStoppedAndStrictHuaweiCloudComplexity() {
        setUser(2L, "USER");
        CloudEcsInstance running = stoppedInstance(5L, 2L, "s6.small.1", 1, 1);
        running.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(5L)).thenReturn(running);

        EcsResetPasswordRequest req = new EcsResetPasswordRequest();
        req.setNewPassword("ValidPass@2026");

        assertThatThrownBy(() -> ecsService.resetPassword(5L, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        CloudEcsInstance stopped = stoppedInstance(6L, 2L, "s6.small.1", 1, 1);
        when(cloudEcsInstanceMapper.selectById(6L)).thenReturn(stopped);

        // Only 2 categories (lowercase + digits) -> rejected 400
        req.setNewPassword("onlylower12345");
        assertThatThrownBy(() -> ecsService.resetPassword(6L, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Too long (> 26 chars) -> rejected 400
        req.setNewPassword("Abc@123456789012345678901234");
        assertThatThrownBy(() -> ecsService.resetPassword(6L, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        verifyNoInteractions(cloudEcsClient);

        // Valid complex password -> passes
        req.setNewPassword("ValidPass@2026");
        ecsService.resetPassword(6L, req);
        verify(cloudEcsClient).resetPassword("mock-ecs-6", "ValidPass@2026");
    }

    @Test
    void changeOsValidatesMinDiskAndKeypairOwnershipAndDispatchesAsyncTask() {
        setUser(2L, "USER");
        CloudEcsInstance stopped = stoppedInstance(7L, 2L, "s6.small.1", 1, 1);
        stopped.setSystemDiskGb(40);
        when(cloudEcsInstanceMapper.selectById(7L)).thenReturn(stopped);

        when(cloudCatalogService.getPublicImages(false)).thenReturn(List.of(
                new ImageOptionVO("win-2022", "Windows Server 2022", "Windows", "2022", 60, "mock"),
                new ImageOptionVO("openeuler-22.03-lts", "openEuler 22.03", "Linux", "22.03", 40, "mock")
        ));

        EcsChangeOsRequest tooSmallDisk = new EcsChangeOsRequest();
        tooSmallDisk.setImageId("win-2022");
        tooSmallDisk.setAuthType("PASSWORD");
        tooSmallDisk.setAdminPassword("ValidPass@2026");
        assertThatThrownBy(() -> ecsService.changeOs(7L, tooSmallDisk))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        CloudKeyPair otherUserKp = new CloudKeyPair();
        otherUserKp.setId(99L);
        otherUserKp.setUserId(1L);
        otherUserKp.setName("other-kp");
        otherUserKp.setCloudKeypairName("other-kp");
        when(cloudKeyPairMapper.selectById(99L)).thenReturn(otherUserKp);

        EcsChangeOsRequest stolenKp = new EcsChangeOsRequest();
        stolenKp.setImageId("openeuler-22.03-lts");
        stolenKp.setAuthType("KEYPAIR");
        stolenKp.setKeypairId(99L);
        assertThatThrownBy(() -> ecsService.changeOs(7L, stolenKp))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        CloudKeyPair ownKp = new CloudKeyPair();
        ownKp.setId(88L);
        ownKp.setUserId(2L);
        ownKp.setName("my-kp");
        ownKp.setCloudKeypairName("my-kp-cloud");
        when(cloudKeyPairMapper.selectById(88L)).thenReturn(ownKp);

        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId("task-changeos-1");
        task.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 7L, "CHANGE_OS")).thenReturn(task);

        EcsChangeOsRequest valid = new EcsChangeOsRequest();
        valid.setImageId("openeuler-22.03-lts");
        valid.setAuthType("KEYPAIR");
        valid.setKeypairId(88L);
        EcsCreateResponseVO resp = ecsService.changeOs(7L, valid);
        assertThat(resp.getTaskId()).isEqualTo("task-changeos-1");
        assertThat(stopped.getStatus()).isEqualTo("CHANGING_OS");
        verify(ecsAsyncWorker).executeChangeOs(
                eq("task-changeos-1"), eq(7L), eq("mock-ecs-7"), eq("openeuler-22.03-lts"),
                eq("KEYPAIR"), eq(null), eq(88L), eq("my-kp"), eq("my-kp-cloud"),
                eq(null), eq(null), eq(null), eq("STOPPED")
        );
    }

    @Test
    void asyncWorkerResizeRebootAndChangeOsRollbackPreviousStatusOnFailure() {
        CloudEcsInstance resizeInst = stoppedInstance(10L, 2L, "s6.small.1", 1, 1);
        resizeInst.setStatus("RESIZING");
        resizeInst.setCloudInstanceId("mock-ecs-fail-cloud-10");
        CloudAsyncTask resizeTask = new CloudAsyncTask();
        resizeTask.setTaskId("t-res-fail");
        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(resizeTask);
        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(resizeInst);

        realWorker.executeResizeEcs("t-res-fail", 10L, "mock-ecs-fail-cloud-10",
                "s6.large.2", 2, 4, null, "STOPPED");
        assertThat(resizeInst.getStatus()).isEqualTo("STOPPED");
        assertThat(resizeInst.getFlavorId()).isEqualTo("s6.small.1");
        assertThat(resizeInst.getVcpu()).isEqualTo(1);
        assertThat(resizeTask.getStatus()).isEqualTo("FAILED");

        // Success case for ChangeOS
        CloudEcsInstance changeInst = stoppedInstance(11L, 2L, "s6.small.1", 1, 1);
        changeInst.setStatus("CHANGING_OS");
        CloudAsyncTask changeTask = new CloudAsyncTask();
        changeTask.setTaskId("t-chg-ok");
        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(changeTask);
        when(cloudEcsInstanceMapper.selectById(11L)).thenReturn(changeInst);

        realWorker.executeChangeOs("t-chg-ok", 11L, "mock-ecs-11", "openeuler-22.03-lts",
                "KEYPAIR", null, 88L, "my-kp", "my-kp-cloud", null, null, null, "STOPPED");
        assertThat(changeInst.getStatus()).isEqualTo("RUNNING");
        assertThat(changeInst.getImageId()).isEqualTo("openeuler-22.03-lts");
        assertThat(changeInst.getAuthType()).isEqualTo("KEYPAIR");
        assertThat(changeTask.getStatus()).isEqualTo("SUCCESS");

        // Failure rollback case for Reboot
        CloudEcsInstance rebootInst = stoppedInstance(12L, 2L, "s6.small.1", 1, 1);
        rebootInst.setStatus("REBOOTING");
        CloudAsyncTask rebootTask = new CloudAsyncTask();
        rebootTask.setTaskId("t-reb-fail");
        when(cloudAsyncTaskMapper.selectOne(any())).thenReturn(rebootTask);
        when(cloudEcsInstanceMapper.selectById(12L)).thenReturn(rebootInst);

        realWorker.executeRebootEcs("t-reb-fail", 12L, "mock-ecs-fail-cloud-12", "HARD", "RUNNING");
        assertThat(rebootInst.getStatus()).isEqualTo("RUNNING");
        assertThat(rebootTask.getStatus()).isEqualTo("FAILED");
    }

    @Test
    void auditAndApiLogSanitizationMasksAdminPasswordVariants() {
        EcsReinstallOsRequest reinstall = new EcsReinstallOsRequest();
        reinstall.setAuthType("PASSWORD");
        reinstall.setAdminPassword("SecretOsPass@2026");
        assertThat(reinstall.getAdminPassword()).isEqualTo("SecretOsPass@2026");

        CloudApiLogService logService = new CloudApiLogService(null, new IaasProperties());
        String masked = logService.sanitizeErrorMessage(
                "request failed: adminPass=SecretOsPass@2026, newPassword: TopSecret@2026"
        );
        assertThat(masked).doesNotContain("SecretOsPass@2026").doesNotContain("TopSecret@2026").contains("***");
    }
}
