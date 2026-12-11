package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EvsAttachRequest;
import com.biyelunwen.iaas.dto.EvsCreateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EvsVolumeVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EvsServiceTest {

    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private UserQuotaMapper userQuotaMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudEvsClient cloudEvsClient;

    private EvsService evsService;

    @BeforeEach
    void setUp() {
        evsService = new EvsService(
                cloudEvsVolumeMapper,
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudEvsClient,
                new CloudProperties()
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void createVolumeEnforcesEvsGbQuotaBeforeCallingCloud() {
        setSession(2L, "student01", "USER");

        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEvsCount(5);
        quota.setMaxEvsGb(100);

        CloudEvsVolume existing = new CloudEvsVolume();
        existing.setSizeGb(80);
        existing.setStatus("AVAILABLE");

        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(existing));

        EvsCreateRequest overReq = new EvsCreateRequest();
        overReq.setName("data-disk-over");
        overReq.setVolumeType("SSD");
        overReq.setSizeGb(30); // 80 + 30 = 110 > 100

        assertThatThrownBy(() -> evsService.createVolume(overReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());

        verify(cloudEvsVolumeMapper, never()).insert(any(CloudEvsVolume.class));
        verifyNoInteractions(cloudEvsClient);

        // Within quota succeeds
        EvsCreateRequest okReq = new EvsCreateRequest();
        okReq.setName("data-disk-ok");
        okReq.setVolumeType("SSD");
        okReq.setSizeGb(20);
        when(cloudEvsClient.createVolume(any())).thenReturn("mock-evs-001");

        EvsVolumeVO created = evsService.createVolume(okReq);
        assertThat(created.getCloudVolumeId()).isEqualTo("mock-evs-001");
        assertThat(created.getStatus()).isEqualTo("AVAILABLE");
        verify(cloudEvsVolumeMapper).insert(any(CloudEvsVolume.class));
    }

    @Test
    void attachDetachAndDeleteLifecycleEnforcesStateAndOwnership() {
        setSession(2L, "student01", "USER");

        CloudEvsVolume volume = new CloudEvsVolume();
        volume.setId(10L);
        volume.setUserId(2L);
        volume.setCloudVolumeId("mock-evs-10");
        volume.setStatus("AVAILABLE");

        CloudEcsInstance otherUsersEcs = new CloudEcsInstance();
        otherUsersEcs.setId(99L);
        otherUsersEcs.setUserId(1L);
        otherUsersEcs.setCloudInstanceId("mock-ecs-99");
        otherUsersEcs.setStatus("RUNNING");

        when(cloudEvsVolumeMapper.selectById(10L)).thenReturn(volume);
        when(cloudEcsInstanceMapper.selectById(99L)).thenReturn(otherUsersEcs);

        // Cross-user attach rejected with 403
        EvsAttachRequest crossReq = new EvsAttachRequest();
        crossReq.setEcsId(99L);
        assertThatThrownBy(() -> evsService.attachVolume(10L, crossReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        // Own CREATING ECS rejected with 409
        CloudEcsInstance ownEcs = new CloudEcsInstance();
        ownEcs.setId(20L);
        ownEcs.setUserId(2L);
        ownEcs.setCloudInstanceId("mock-ecs-20");
        ownEcs.setInstanceName("lab-ecs");
        ownEcs.setStatus("CREATING");
        when(cloudEcsInstanceMapper.selectById(20L)).thenReturn(ownEcs);

        EvsAttachRequest ownReq = new EvsAttachRequest();
        ownReq.setEcsId(20L);
        assertThatThrownBy(() -> evsService.attachVolume(10L, ownReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        // Attach to RUNNING ECS succeeds
        ownEcs.setStatus("RUNNING");
        EvsVolumeVO attached = evsService.attachVolume(10L, ownReq);
        assertThat(attached.getStatus()).isEqualTo("IN_USE");
        assertThat(attached.getAttachedEcsId()).isEqualTo(20L);
        assertThat(attached.getDeviceName()).isEqualTo("/dev/vdb");
        verify(cloudEvsClient).attachVolume("mock-evs-10", "mock-ecs-20", "/dev/vdb");

        // Delete while IN_USE rejected with 409
        assertThatThrownBy(() -> evsService.deleteVolume(10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);
        verify(cloudEvsClient, never()).deleteVolume(any());

        // Detach then delete succeeds
        EvsVolumeVO detached = evsService.detachVolume(10L);
        assertThat(detached.getStatus()).isEqualTo("AVAILABLE");
        assertThat(detached.getAttachedEcsId()).isNull();
        verify(cloudEvsClient).detachVolume("mock-evs-10", "mock-ecs-20");

        evsService.deleteVolume(10L);
        assertThat(volume.getStatus()).isEqualTo("DELETED");
        verify(cloudEvsClient).deleteVolume("mock-evs-10");
    }

    @Test
    void crossUserVolumeAccessRejectedWith403() {
        setSession(2L, "student01", "USER");

        CloudEvsVolume otherVolume = new CloudEvsVolume();
        otherVolume.setId(77L);
        otherVolume.setUserId(1L);
        otherVolume.setStatus("AVAILABLE");
        when(cloudEvsVolumeMapper.selectById(77L)).thenReturn(otherVolume);

        assertThatThrownBy(() -> evsService.deleteVolume(77L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }
}
