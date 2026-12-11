package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EvsResizeRequest;
import com.biyelunwen.iaas.dto.EvsSnapshotCreateRequest;
import com.biyelunwen.iaas.entity.CloudEvsSnapshot;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEvsSnapshotMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EvsResizeResponseVO;
import com.biyelunwen.iaas.vo.EvsSnapshotVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase11BEvsVolumeAndSnapshotTest {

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
    @Mock
    private CloudEvsSnapshotMapper cloudEvsSnapshotMapper;

    private EvsService evsService;

    @BeforeEach
    void setUp() {
        evsService = new EvsService(
                cloudEvsVolumeMapper,
                cloudEcsInstanceMapper,
                userQuotaMapper,
                sysUserMapper,
                cloudEvsClient,
                new CloudProperties(),
                cloudEvsSnapshotMapper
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

    private CloudEvsVolume volume(Long id, Long userId, int sizeGb, String status) {
        CloudEvsVolume vol = new CloudEvsVolume();
        vol.setId(id);
        vol.setUserId(userId);
        vol.setCloudVolumeId("mock-evs-" + id);
        vol.setVolumeName("data-vol-" + id);
        vol.setVolumeType("GPSSD");
        vol.setSizeGb(sizeGb);
        vol.setStatus(status);
        vol.setDeviceName("/dev/vdb");
        return vol;
    }

    @Test
    void resizeVolumeValidatesShrinkQuotaStatusAndHandlesOnlineHintOrFailureRollback() {
        setSession(2L, "student01", "USER");

        CloudEvsVolume availVol = volume(10L, 2L, 50, "AVAILABLE");
        when(cloudEvsVolumeMapper.selectById(10L)).thenReturn(availVol);

        // Shrink / equal rejected 400
        EvsResizeRequest shrinkReq = new EvsResizeRequest();
        shrinkReq.setNewSizeGb(50);
        assertThatThrownBy(() -> evsService.resizeVolume(10L, shrinkReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Bad status rejected 409
        CloudEvsVolume deleting = volume(11L, 2L, 50, "DELETING");
        when(cloudEvsVolumeMapper.selectById(11L)).thenReturn(deleting);
        EvsResizeRequest okReq = new EvsResizeRequest();
        okReq.setNewSizeGb(80);
        assertThatThrownBy(() -> evsService.resizeVolume(11L, okReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(409);

        // Quota exceeded rejected
        UserQuota quota = new UserQuota();
        quota.setUserId(2L);
        quota.setMaxEvsGb(100);
        when(userQuotaMapper.selectOne(any())).thenReturn(quota);
        CloudEvsVolume existingOther = volume(12L, 2L, 40, "AVAILABLE");
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(availVol, existingOther)); // used = 90 GB

        EvsResizeRequest overReq = new EvsResizeRequest();
        overReq.setNewSizeGb(70); // +20 -> 110 > 100
        assertThatThrownBy(() -> evsService.resizeVolume(10L, overReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ErrorCode.QUOTA_EXCEEDED.getCode());
        verifyNoInteractions(cloudEvsClient);

        // Cloud failure restores previous status and keeps original sizeGb
        doThrow(new BusinessException(ErrorCode.CLOUD_API_ERROR, "Cloud resize fail"))
                .when(cloudEvsClient).resizeVolume("mock-evs-10", 55);
        EvsResizeRequest failReq = new EvsResizeRequest();
        failReq.setNewSizeGb(55);
        assertThatThrownBy(() -> evsService.resizeVolume(10L, failReq))
                .isInstanceOf(BusinessException.class);
        assertThat(availVol.getStatus()).isEqualTo("AVAILABLE");
        assertThat(availVol.getSizeGb()).isEqualTo(50);

        // Offline AVAILABLE success
        EvsResizeRequest offlineOk = new EvsResizeRequest();
        offlineOk.setNewSizeGb(55);
        org.mockito.Mockito.doNothing().when(cloudEvsClient).resizeVolume("mock-evs-10", 55);
        EvsResizeResponseVO offlineResp = evsService.resizeVolume(10L, offlineOk);
        assertThat(offlineResp.getPreviousSizeGb()).isEqualTo(50);
        assertThat(offlineResp.getNewSizeGb()).isEqualTo(55);
        assertThat(offlineResp.isOnlineExpanded()).isFalse();
        assertThat(offlineResp.getOsResizeHint()).isNull();
        assertThat(availVol.getSizeGb()).isEqualTo(55);

        // Online IN_USE success includes OS hint
        CloudEvsVolume inUseVol = volume(13L, 2L, 40, "IN_USE");
        when(cloudEvsVolumeMapper.selectById(13L)).thenReturn(inUseVol);
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(inUseVol));
        EvsResizeRequest onlineOk = new EvsResizeRequest();
        onlineOk.setNewSizeGb(60);
        EvsResizeResponseVO onlineResp = evsService.resizeVolume(13L, onlineOk);
        assertThat(onlineResp.isOnlineExpanded()).isTrue();
        assertThat(onlineResp.getStatus()).isEqualTo("IN_USE");
        assertThat(onlineResp.getOsResizeHint()).contains("growpart").contains("/dev/vdb");
    }

    @Test
    void snapshotLifecycleEnforcesMountedRollbackBlockAndVolumeDeleteGuard() {
        setSession(2L, "student01", "USER");
        CloudEvsVolume inUseVol = volume(20L, 2L, 80, "IN_USE");
        when(cloudEvsVolumeMapper.selectById(20L)).thenReturn(inUseVol);
        when(cloudEvsClient.createSnapshot("mock-evs-20", "snap-before-ops", "pre-change", true))
                .thenReturn("mock-snap-20");

        EvsSnapshotCreateRequest createReq = new EvsSnapshotCreateRequest();
        createReq.setName("snap-before-ops");
        createReq.setDescription("pre-change");
        EvsSnapshotVO created = evsService.createSnapshot(20L, createReq);
        assertThat(created.getCloudSnapshotId()).isEqualTo("mock-snap-20");
        assertThat(created.getSizeGb()).isEqualTo(80);
        assertThat(created.getVolumeName()).isEqualTo("data-vol-20");
        verify(cloudEvsSnapshotMapper).insert(any(CloudEvsSnapshot.class));

        // Rollback blocked with 409 when source volume is IN_USE
        CloudEvsSnapshot snap = new CloudEvsSnapshot();
        snap.setId(500L);
        snap.setUserId(2L);
        snap.setVolumeId(20L);
        snap.setCloudSnapshotId("mock-snap-20");
        snap.setName("snap-before-ops");
        snap.setSizeGb(80);
        snap.setStatus("AVAILABLE");
        snap.setCreatedAt(LocalDateTime.now());
        when(cloudEvsSnapshotMapper.selectById(500L)).thenReturn(snap);

        assertThatThrownBy(() -> evsService.rollbackSnapshot(500L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(409);
                    assertThat(be.getMessage()).contains("先卸载");
                });
        verify(cloudEvsClient, never()).rollbackSnapshot(anyString(), anyString());

        // Detach -> volume becomes AVAILABLE -> rollback succeeds
        inUseVol.setStatus("AVAILABLE");
        EvsSnapshotVO rolledBack = evsService.rollbackSnapshot(500L);
        assertThat(rolledBack.getVolumeStatus()).isEqualTo("AVAILABLE");
        verify(cloudEvsClient).rollbackSnapshot("mock-snap-20", "mock-evs-20");

        // Deleting volume while snapshots still exist -> 409 Conflict
        when(cloudEvsSnapshotMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> evsService.deleteVolume(20L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(409);
                    assertThat(be.getMessage()).contains("关联快照");
                });
        verify(cloudEvsClient, never()).deleteVolume(anyString());

        // Delete snapshot then delete volume succeeds
        evsService.deleteSnapshot(500L);
        verify(cloudEvsClient).deleteSnapshot("mock-snap-20");
        verify(cloudEvsSnapshotMapper).deleteById(500L);

        when(cloudEvsSnapshotMapper.selectCount(any())).thenReturn(0L);
        evsService.deleteVolume(20L);
        verify(cloudEvsClient).deleteVolume("mock-evs-20");
    }

    @Test
    void listSnapshotsEnrichesVolumeAndCrossUserAccessReturns403() {
        setSession(2L, "student01", "USER");

        CloudEvsVolume otherVol = volume(90L, 1L, 100, "AVAILABLE");
        when(cloudEvsVolumeMapper.selectById(90L)).thenReturn(otherVol);
        assertThatThrownBy(() -> evsService.resizeVolume(90L, new EvsResizeRequest() {{ setNewSizeGb(120); }}))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> evsService.listSnapshots(90L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        CloudEvsSnapshot otherSnap = new CloudEvsSnapshot();
        otherSnap.setId(900L);
        otherSnap.setUserId(1L);
        otherSnap.setVolumeId(90L);
        otherSnap.setStatus("AVAILABLE");
        when(cloudEvsSnapshotMapper.selectById(900L)).thenReturn(otherSnap);

        assertThatThrownBy(() -> evsService.rollbackSnapshot(900L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> evsService.deleteSnapshot(900L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // ADMIN listSnapshots enriches username + volume metadata
        setSession(1L, "admin", "ADMIN");
        SysUser owner = new SysUser();
        owner.setId(1L);
        owner.setUsername("admin");
        when(cloudEvsSnapshotMapper.selectList(any())).thenReturn(List.of(otherSnap));
        when(sysUserMapper.selectByIds(any())).thenReturn(List.of(owner));
        when(cloudEvsVolumeMapper.selectByIds(any())).thenReturn(List.of(otherVol));

        List<EvsSnapshotVO> list = evsService.listSnapshots(null);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getOwnerUsername()).isEqualTo("admin");
        assertThat(list.get(0).getVolumeName()).isEqualTo("data-vol-90");
        assertThat(list.get(0).getVolumeSizeGb()).isEqualTo(100);
    }
}
