package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.evs.v2.EvsClient;
import com.huaweicloud.sdk.evs.v2.model.CreateSnapshotRequest;
import com.huaweicloud.sdk.evs.v2.model.CreateSnapshotResponse;
import com.huaweicloud.sdk.evs.v2.model.DeleteSnapshotRequest;
import com.huaweicloud.sdk.evs.v2.model.DeleteSnapshotResponse;
import com.huaweicloud.sdk.evs.v2.model.JobEntities;
import com.huaweicloud.sdk.evs.v2.model.ResizeVolumeRequest;
import com.huaweicloud.sdk.evs.v2.model.ResizeVolumeResponse;
import com.huaweicloud.sdk.evs.v2.model.RollbackSnapshotRequest;
import com.huaweicloud.sdk.evs.v2.model.RollbackSnapshotResponse;
import com.huaweicloud.sdk.evs.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.evs.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.evs.v2.model.SnapshotDetails;
import com.huaweicloud.sdk.evs.v2.model.SubJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase11BHuaweiEvsSdkTest {

    @Mock
    private EvsClient evsClient;
    @Mock
    private EcsClient ecsClient;

    private HuaweiCloudEvsClient client;

    @BeforeEach
    void setUp() {
        CloudProperties props = new CloudProperties();
        props.setMode("huaweicloud");
        props.getHuaweicloud().setRegion("cn-north-4");
        client = new HuaweiCloudEvsClient(props, evsClient, ecsClient);
    }

    @Test
    void resizeVolumeSendsOsExtendAndExtractsShowJobFailure() {
        when(evsClient.resizeVolume(any(ResizeVolumeRequest.class)))
                .thenReturn(new ResizeVolumeResponse().withJobId("job-evs-ok"));
        when(evsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse().withStatus(ShowJobResponse.StatusEnum.SUCCESS));

        client.resizeVolume("vol-01", 120);

        ArgumentCaptor<ResizeVolumeRequest> reqCaptor = ArgumentCaptor.forClass(ResizeVolumeRequest.class);
        verify(evsClient).resizeVolume(reqCaptor.capture());
        assertThat(reqCaptor.getValue().getVolumeId()).isEqualTo("vol-01");
        assertThat(reqCaptor.getValue().getBody().getOsExtend().getNewSize()).isEqualTo(120);

        // Failure case with SubJob
        when(evsClient.resizeVolume(any(ResizeVolumeRequest.class)))
                .thenReturn(new ResizeVolumeResponse().withJobId("job-evs-fail"));
        SubJob subJob = new SubJob()
                .withStatus(SubJob.StatusEnum.FAIL)
                .withErrorCode("EVS.1001")
                .withFailReason("Volume quota insufficient in AZ");
        when(evsClient.showJob(any(ShowJobRequest.class))).thenReturn(
                new ShowJobResponse()
                        .withStatus(ShowJobResponse.StatusEnum.FAIL)
                        .withErrorCode("EVS.0001")
                        .withFailReason("Outer fail")
                        .withEntities(new JobEntities().withSubJobs(List.of(subJob)))
        );

        assertThatThrownBy(() -> client.resizeVolume("vol-01", 200))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(ErrorCode.CLOUD_API_ERROR.getCode());
                    assertThat(be.getMessage())
                            .contains("云硬盘扩容失败")
                            .contains("EVS.1001")
                            .contains("Volume quota insufficient in AZ");
                });
    }

    @Test
    void createRollbackAndDeleteSnapshotInvokeExpectedEvsModels() {
        when(evsClient.createSnapshot(any(CreateSnapshotRequest.class)))
                .thenReturn(new CreateSnapshotResponse()
                        .withSnapshot(new SnapshotDetails().withId("snap-cloud-01")));

        String snapId = client.createSnapshot("vol-01", "pre-upgrade", "daily backup", true);
        assertThat(snapId).isEqualTo("snap-cloud-01");

        ArgumentCaptor<CreateSnapshotRequest> createCaptor = ArgumentCaptor.forClass(CreateSnapshotRequest.class);
        verify(evsClient).createSnapshot(createCaptor.capture());
        assertThat(createCaptor.getValue().getBody().getSnapshot().getVolumeId()).isEqualTo("vol-01");
        assertThat(createCaptor.getValue().getBody().getSnapshot().getName()).isEqualTo("pre-upgrade");
        assertThat(createCaptor.getValue().getBody().getSnapshot().getDescription()).isEqualTo("daily backup");
        assertThat(createCaptor.getValue().getBody().getSnapshot().getForce()).isTrue();

        when(evsClient.rollbackSnapshot(any(RollbackSnapshotRequest.class)))
                .thenReturn(new RollbackSnapshotResponse());
        client.rollbackSnapshot("snap-cloud-01", "vol-01");
        ArgumentCaptor<RollbackSnapshotRequest> rollbackCaptor = ArgumentCaptor.forClass(RollbackSnapshotRequest.class);
        verify(evsClient).rollbackSnapshot(rollbackCaptor.capture());
        assertThat(rollbackCaptor.getValue().getSnapshotId()).isEqualTo("snap-cloud-01");
        assertThat(rollbackCaptor.getValue().getBody().getRollback().getVolumeId()).isEqualTo("vol-01");

        when(evsClient.deleteSnapshot(any(DeleteSnapshotRequest.class))).thenReturn(new DeleteSnapshotResponse());
        client.deleteSnapshot("snap-cloud-01");
        ArgumentCaptor<DeleteSnapshotRequest> deleteCaptor = ArgumentCaptor.forClass(DeleteSnapshotRequest.class);
        verify(evsClient).deleteSnapshot(deleteCaptor.capture());
        assertThat(deleteCaptor.getValue().getSnapshotId()).isEqualTo("snap-cloud-01");
    }
}
