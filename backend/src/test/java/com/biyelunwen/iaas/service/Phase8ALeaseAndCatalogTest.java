package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCatalogClient;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRenewRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.AvailabilityZoneVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EcsSpecVO;
import com.biyelunwen.iaas.vo.FlavorOptionVO;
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

import java.time.LocalDateTime;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase8ALeaseAndCatalogTest {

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
    private CloudCatalogClient cloudCatalogClient;

    private CloudProperties cloudProperties;
    private CloudCatalogService cloudCatalogService;
    private EcsService ecsService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        IaasProperties iaasProperties = new IaasProperties();
        cloudProperties = new CloudProperties();
        cloudProperties.setMode("mock");

        EcsCacheService ecsCacheService = new EcsCacheService(stringRedisTemplate, objectMapper, iaasProperties);
        cloudCatalogService = new CloudCatalogService(
                cloudCatalogClient, stringRedisTemplate, objectMapper, cloudProperties, iaasProperties);

        ecsService = new EcsService(
                cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                null, null, null, null, null, null, null, null, null, null,
                objectMapper, cloudCatalogService);

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.keys(anyString())).thenReturn(Set.of());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void leaseZeroRejectedAndRoleCapsAndRenewalWorkProperly() {
        setSession(2L, "student01", "USER");

        EcsCreateRequest zeroCreateReq = new EcsCreateRequest();
        zeroCreateReq.setInstanceName("vm-zero");
        zeroCreateReq.setFlavorId("s6.small.1");
        zeroCreateReq.setImageId("ubuntu-22.04-server-amd64");
        zeroCreateReq.setAdminPassword("LabPass@2026");
        zeroCreateReq.setLeaseHours(0);

        assertThatThrownBy(() -> ecsService.createInstance(zeroCreateReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // USER > 168 hours rejected on create
        EcsCreateRequest overCapCreateReq = new EcsCreateRequest();
        overCapCreateReq.setInstanceName("vm-overcap");
        overCapCreateReq.setFlavorId("s6.small.1");
        overCapCreateReq.setImageId("ubuntu-22.04-server-amd64");
        overCapCreateReq.setAdminPassword("LabPass@2026");
        overCapCreateReq.setLeaseHours(240);

        assertThatThrownBy(() -> ecsService.createInstance(overCapCreateReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        CloudEcsInstance running = new CloudEcsInstance();
        running.setId(77L);
        running.setUserId(2L);
        running.setStatus("RUNNING");
        running.setLeaseAction("DELETE");
        LocalDateTime futureExpire = LocalDateTime.now().plusHours(10);
        running.setLeaseExpireAt(futureExpire);
        when(cloudEcsInstanceMapper.selectById(77L)).thenReturn(running);

        // Renew from future expire adds onto existing future expiration & keeps DELETE action
        EcsLeaseRenewRequest renewReq = new EcsLeaseRenewRequest();
        renewReq.setExtendHours(6);
        EcsInstanceVO renewed = ecsService.renewLease(77L, renewReq);
        assertThat(renewed.getLeaseExpireAt()).isEqualTo(futureExpire.plusHours(6));
        assertThat(renewed.getLeaseAction()).isEqualTo("DELETE");

        // Renew exceeding USER 168h cap rejected
        EcsLeaseRenewRequest tooMuchRenew = new EcsLeaseRenewRequest();
        tooMuchRenew.setExtendHours(165);
        assertThatThrownBy(() -> ecsService.renewLease(77L, tooMuchRenew))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // ADMIN can set up to 720h and clear via permanent=true, then renew from now
        setSession(1L, "admin", "ADMIN");
        EcsLeaseRequest adminSet = new EcsLeaseRequest();
        adminSet.setLeaseHours(720);
        adminSet.setLeaseAction("STOP");
        EcsInstanceVO adminUpdated = ecsService.updateLease(77L, adminSet);
        assertThat(adminUpdated.getLeaseExpireAt()).isAfter(LocalDateTime.now().plusHours(719));

        EcsLeaseRequest clear = new EcsLeaseRequest();
        clear.setPermanent(true);
        EcsInstanceVO cleared = ecsService.updateLease(77L, clear);
        assertThat(cleared.getLeaseExpireAt()).isNull();

        EcsLeaseRenewRequest fromNow = new EcsLeaseRenewRequest();
        fromNow.setExtendHours(24);
        EcsInstanceVO renewedFromNow = ecsService.renewLease(77L, fromNow);
        assertThat(renewedFromNow.getLeaseExpireAt()).isAfter(LocalDateTime.now().plusHours(23));
    }

    @Test
    void huaweicloudModeRequiresVpcOrSubnetWhenAutoCreateIsDisabled() {
        setSession(2L, "student01", "USER");
        cloudProperties.setMode("huaweicloud");

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEcsCount(5);
        quota.setMaxVcpu(16);
        quota.setMaxMemoryGb(32);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of());

        EcsCreateRequest req = new EcsCreateRequest();
        req.setInstanceName("real-cloud-vm");
        req.setFlavorId("s6.small.1");
        req.setImageId("ims-uuid-123");
        req.setAdminPassword("LabPass@2026");
        req.setAutoCreateDefaultNetwork(false);

        assertThatThrownBy(() -> ecsService.createInstance(req))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        verifyNoInteractions(ecsAsyncWorker);
    }

    @Test
    void catalogServiceCachesInRedisBypassesOnForceRefreshAndEnrichesSpecs() {
        List<AvailabilityZoneVO> azs = List.of(new AvailabilityZoneVO("cn-north-4a", "cn-north-4a", true));
        List<ImageOptionVO> imgs = List.of(new ImageOptionVO("img-uuid-1", "Ubuntu 22.04", "Linux", "22.04", 40, "ims"));
        List<FlavorOptionVO> flavors = List.of(
                new FlavorOptionVO("s6.large.2", "s6.large.2", 2, 4, 0.28, "2C4G", "ecs")
        );

        when(cloudCatalogClient.listAvailabilityZones()).thenReturn(azs);
        when(cloudCatalogClient.listPublicImages()).thenReturn(imgs);
        when(cloudCatalogClient.listOfficialFlavors(any())).thenReturn(flavors);

        final java.util.Map<String, String> redisStore = new java.util.HashMap<>();
        when(valueOperations.get(anyString())).thenAnswer(inv -> redisStore.get(inv.<String>getArgument(0)));
        org.mockito.Mockito.doAnswer(inv -> {
            redisStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOperations).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        cloudProperties.setMode("huaweicloud");
        EcsSpecVO first = ecsService.getSpecs(false);
        assertThat(first.getRegion()).isEqualTo("cn-north-4");
        assertThat(first.getAvailabilityZones()).hasSize(1);
        assertThat(first.getImages()).hasSize(1);
        assertThat(first.getImages().get(0).getImageId()).isEqualTo("img-uuid-1");
        assertThat(first.getCustomOptions().getLeasePresets()).containsExactly(2, 6, 12, 24, 72, 168);
        assertThat(first.getCustomOptions().getMaxLeaseHoursForUser()).isEqualTo(168);
        assertThat(first.getCustomOptions().getMaxLeaseHoursForAdmin()).isEqualTo(720);
        assertThat(first.getCustomOptions().getDefaultLeaseAction()).isEqualTo("STOP");

        // Second call hits Redis without calling client again
        ecsService.getSpecs(false);
        verify(cloudCatalogClient, times(1)).listAvailabilityZones();
        verify(cloudCatalogClient, times(1)).listPublicImages();

        // forceRefresh=true bypasses Redis read and queries client again
        ecsService.getSpecs(true);
        verify(cloudCatalogClient, times(2)).listAvailabilityZones();
        verify(cloudCatalogClient, times(2)).listPublicImages();
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }
}
