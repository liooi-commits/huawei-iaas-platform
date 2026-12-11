package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EipAllocateRequest;
import com.biyelunwen.iaas.dto.EipBindRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EipVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EipServiceTest {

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

    private EipService eipService;

    @BeforeEach
    void setUp() {
        eipService = new EipService(
                cloudEipMapper,
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudNetworkClient,
                ecsCacheService,
                new CloudProperties()
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void allocateEipEnforcesMaxEipQuotaBeforeCallingCloud() {
        setSession(2L, "student01", "USER");

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEipCount(2);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEipMapper.selectCount(any())).thenReturn(2L);

        EipAllocateRequest req = new EipAllocateRequest();
        req.setBandwidthMbps(5);

        assertThatThrownBy(() -> eipService.allocateEip(req))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());

        verify(cloudEipMapper, never()).insert(any(CloudEip.class));
        verifyNoInteractions(cloudNetworkClient);

        // Within quota succeeds
        when(cloudEipMapper.selectCount(any())).thenReturn(1L);
        when(cloudNetworkClient.allocateEip(5, "traffic", "cn-north-4"))
                .thenReturn(new CloudNetworkClient.EipAllocateOutcome("mock-eip-1", "121.36.10.20"));

        EipVO allocated = eipService.allocateEip(req);
        assertThat(allocated.getStatus()).isEqualTo("UNBOUND");
        assertThat(allocated.getPublicIp()).isEqualTo("121.36.10.20");
    }

    @Test
    void bindUnbindReleaseSyncsEcsPublicIpEvictsCacheAndEnforcesOwnership() {
        setSession(2L, "student01", "USER");

        CloudEip eip = new CloudEip();
        eip.setId(10L);
        eip.setUserId(2L);
        eip.setCloudEipId("mock-eip-10");
        eip.setPublicIp("121.36.20.30");
        eip.setStatus("UNBOUND");
        when(cloudEipMapper.selectById(10L)).thenReturn(eip);

        // Cross-user target ECS -> 403
        CloudEcsInstance otherEcs = new CloudEcsInstance();
        otherEcs.setId(99L);
        otherEcs.setUserId(1L);
        otherEcs.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(99L)).thenReturn(otherEcs);

        EipBindRequest crossBind = new EipBindRequest();
        crossBind.setEcsId(99L);
        assertThatThrownBy(() -> eipService.bindEip(10L, crossBind))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        // ECS already has public IP -> 409
        CloudEcsInstance busyEcs = new CloudEcsInstance();
        busyEcs.setId(20L);
        busyEcs.setUserId(2L);
        busyEcs.setStatus("RUNNING");
        busyEcs.setPublicIp("121.36.1.1");
        when(cloudEcsInstanceMapper.selectById(20L)).thenReturn(busyEcs);

        EipBindRequest busyBind = new EipBindRequest();
        busyBind.setEcsId(20L);
        assertThatThrownBy(() -> eipService.bindEip(10L, busyBind))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        // Valid bind updates ECS publicIp & evicts ECS cache
        CloudEcsInstance ownEcs = new CloudEcsInstance();
        ownEcs.setId(21L);
        ownEcs.setUserId(2L);
        ownEcs.setCloudInstanceId("mock-ecs-21");
        ownEcs.setInstanceName("lab-ecs");
        ownEcs.setPrivateIp("192.168.10.21");
        ownEcs.setStatus("RUNNING");
        when(cloudEcsInstanceMapper.selectById(21L)).thenReturn(ownEcs);
        when(cloudEipMapper.selectCount(any())).thenReturn(0L);

        EipBindRequest okBind = new EipBindRequest();
        okBind.setEcsId(21L);
        EipVO bound = eipService.bindEip(10L, okBind);
        assertThat(bound.getStatus()).isEqualTo("BOUND");
        assertThat(bound.getBoundEcsId()).isEqualTo(21L);
        assertThat(ownEcs.getPublicIp()).isEqualTo("121.36.20.30");
        verify(cloudNetworkClient).bindEip("mock-eip-10", "mock-ecs-21");
        verify(ecsCacheService, times(1)).evictAllEcsLists();

        // Releasing while BOUND -> 409
        assertThatThrownBy(() -> eipService.releaseEip(10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        // Unbind clears ECS publicIp & evicts cache again
        EipVO unbound = eipService.unbindEip(10L);
        assertThat(unbound.getStatus()).isEqualTo("UNBOUND");
        assertThat(ownEcs.getPublicIp()).isNull();
        verify(cloudNetworkClient).unbindEip("mock-eip-10");
        verify(ecsCacheService, times(2)).evictAllEcsLists();

        // Release when UNBOUND -> RELEASED
        eipService.releaseEip(10L);
        assertThat(eip.getStatus()).isEqualTo("RELEASED");
        verify(cloudNetworkClient).releaseEip("mock-eip-10");
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }
}
