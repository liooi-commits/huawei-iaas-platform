package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EcsSpecVO;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HuaweiFlavorCatalogAndCustomEcsTest {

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

    private CloudProperties cloudProperties;
    private EcsService ecsService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        EcsCacheService ecsCacheService = new EcsCacheService(stringRedisTemplate, objectMapper, new IaasProperties());
        cloudProperties = new CloudProperties();
        cloudProperties.setMode("mock");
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
    void officialAndCustomFlavorResolutionAndDiskValidation() {
        // Official combo resolves exact flavorId
        HuaweiFlavorCatalog.ResolvedFlavor official = HuaweiFlavorCatalog.resolveForCreate(
                null, 4, 8, 80, "SSD", false, "huaweicloud");
        assertThat(official.flavorId()).isEqualTo("c6.xlarge.2");
        assertThat(official.officialMatch()).isTrue();
        assertThat(official.systemDiskGb()).isEqualTo(80);
        assertThat(official.systemDiskType()).isEqualTo("SSD");

        // Non-standard combo succeeds as custom-2c16g in mock mode
        HuaweiFlavorCatalog.ResolvedFlavor mockCustom = HuaweiFlavorCatalog.resolveForCreate(
                null, 2, 16, 40, "GPSSD", false, "mock");
        assertThat(mockCustom.flavorId()).isEqualTo("custom-2c16g");
        assertThat(mockCustom.officialMatch()).isFalse();

        // Non-standard combo rejected in huaweicloud mode when autoMatch=false
        assertThatThrownBy(() -> HuaweiFlavorCatalog.resolveForCreate(
                null, 2, 16, 40, "GPSSD", false, "huaweicloud"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // Non-standard combo upgrades to nearest official (4C16G -> c6.xlarge.4) when autoMatch=true
        HuaweiFlavorCatalog.ResolvedFlavor matched = HuaweiFlavorCatalog.resolveForCreate(
                null, 2, 16, 40, "GPSSD", true, "huaweicloud");
        assertThat(matched.flavorId()).isEqualTo("c6.xlarge.4");
        assertThat(matched.vcpu()).isEqualTo(4);
        assertThat(matched.memoryGb()).isEqualTo(16);
        assertThat(matched.upgradedToOfficial()).isTrue();

        // Invalid disk size (<40 or >200) rejected with 400
        assertThatThrownBy(() -> HuaweiFlavorCatalog.resolveForCreate(
                null, 1, 1, 20, "GPSSD", false, "mock"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThatThrownBy(() -> HuaweiFlavorCatalog.resolveForCreate(
                null, 1, 1, 500, "GPSSD", false, "mock"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    @Test
    void createInstanceWithAutoMatchedFlavorChecksQuotaAgainstUpgradedSpecsAndPersistsLease() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        // 1) In huaweicloud mode with autoMatch=true, 2C16G upgrades to 4C16G -> fails quota maxVcpu=2
        cloudProperties.setMode("huaweicloud");
        UserQuota tightQuota = new UserQuota();
        tightQuota.setUserId(2L);
        tightQuota.setMaxEcsCount(3);
        tightQuota.setMaxVcpu(2);
        tightQuota.setMaxMemoryGb(16);
        when(userQuotaMapper.selectOne(any())).thenReturn(tightQuota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());

        EcsCreateRequest autoMatchReq = new EcsCreateRequest();
        autoMatchReq.setInstanceName("custom-matched-vm");
        autoMatchReq.setVcpu(2);
        autoMatchReq.setMemoryGb(16);
        autoMatchReq.setAutoMatchOfficialFlavor(true);
        autoMatchReq.setImageId("ubuntu-22.04-server-amd64");
        autoMatchReq.setAdminPassword("LabPass@2026");

        assertThatThrownBy(() -> ecsService.createInstance(autoMatchReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());
        verifyNoInteractions(ecsAsyncWorker);

        // 2) In mock mode with generous quota, custom 2C16G + 100GB SSD + 24h DELETE lease persists properly
        cloudProperties.setMode("mock");
        UserQuota openQuota = new UserQuota();
        openQuota.setUserId(2L);
        openQuota.setMaxEcsCount(5);
        openQuota.setMaxVcpu(16);
        openQuota.setMaxMemoryGb(32);
        when(userQuotaMapper.selectOne(any())).thenReturn(openQuota);
        when(cloudEcsInstanceMapper.insert(any(CloudEcsInstance.class))).thenAnswer(inv -> {
            CloudEcsInstance e = inv.getArgument(0);
            e.setId(202L);
            return 1;
        });
        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId("task-custom-202");
        task.setStatus("PENDING");
        when(asyncTaskService.createPendingTask(2L, "ECS", 202L, "CREATE")).thenReturn(task);

        EcsCreateRequest mockCustomReq = new EcsCreateRequest();
        mockCustomReq.setInstanceName("custom-lease-vm");
        mockCustomReq.setVcpu(2);
        mockCustomReq.setMemoryGb(16);
        mockCustomReq.setSystemDiskGb(100);
        mockCustomReq.setSystemDiskType("SSD");
        mockCustomReq.setLeaseHours(24);
        mockCustomReq.setLeaseAction("delete");
        mockCustomReq.setImageId("ubuntu-22.04-server-amd64");
        mockCustomReq.setAdminPassword("LabPass@2026");

        EcsCreateResponseVO resp = ecsService.createInstance(mockCustomReq);
        assertThat(resp.getInstanceId()).isEqualTo(202L);

        ArgumentCaptor<CloudEcsInstance> captor = ArgumentCaptor.forClass(CloudEcsInstance.class);
        verify(cloudEcsInstanceMapper).insert(captor.capture());
        CloudEcsInstance saved = captor.getValue();
        assertThat(saved.getFlavorId()).isEqualTo("custom-2c16g");
        assertThat(saved.getSystemDiskGb()).isEqualTo(100);
        assertThat(saved.getSystemDiskType()).isEqualTo("SSD");
        assertThat(saved.getLeaseExpireAt()).isNotNull();
        assertThat(saved.getLeaseAction()).isEqualTo("DELETE");

        EcsSpecVO specs = ecsService.getSpecs();
        assertThat(specs.getCustomOptions().getVcpuOptions()).containsExactly(1, 2, 4, 8);
        assertThat(specs.getCustomOptions().getLeasePresets()).containsExactly(2, 6, 12, 24, 72, 168);
        assertThat(specs.getCustomOptions().getMaxLeaseHoursForUser()).isEqualTo(168);
        assertThat(specs.getCustomOptions().getMaxLeaseHoursForAdmin()).isEqualTo(720);
        assertThat(specs.getOfficialFlavorMap()).hasSize(9);

        // 3) leaseHours=0 is rejected with 400; permanent=true clears leaseExpireAt
        saved.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(202L)).thenReturn(saved);
        EcsLeaseRequest zeroLease = new EcsLeaseRequest();
        zeroLease.setLeaseHours(0);
        zeroLease.setLeaseAction("STOP");
        assertThatThrownBy(() -> ecsService.updateLease(202L, zeroLease))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        EcsLeaseRequest clearLease = new EcsLeaseRequest();
        clearLease.setPermanent(true);
        clearLease.setLeaseAction("STOP");
        EcsInstanceVO cleared = ecsService.updateLease(202L, clearLease);
        assertThat(cleared.getLeaseExpireAt()).isNull();
        assertThat(cleared.getLeaseAction()).isEqualTo("STOP");
    }
}
