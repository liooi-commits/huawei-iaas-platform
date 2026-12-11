package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootServersResponse;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootSeversOption;
import com.huaweicloud.sdk.ecs.v2.model.ChangeServerOsWithCloudInitRequest;
import com.huaweicloud.sdk.ecs.v2.model.ChangeServerOsWithCloudInitResponse;
import com.huaweicloud.sdk.ecs.v2.model.JobEntities;
import com.huaweicloud.sdk.ecs.v2.model.ListResizeFlavorsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ListResizeFlavorsResponse;
import com.huaweicloud.sdk.ecs.v2.model.ListResizeFlavorsResult;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallServerWithCloudInitRequest;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallServerWithCloudInitResponse;
import com.huaweicloud.sdk.ecs.v2.model.ResizeServerRequest;
import com.huaweicloud.sdk.ecs.v2.model.ResizeServerResponse;
import com.huaweicloud.sdk.ecs.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.ecs.v2.model.SubJob;
import com.huaweicloud.sdk.ecs.v2.model.SubJobEntities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase11AHuaweiEcsSdkTest {

    @Mock
    private EcsClient ecsClient;

    private HuaweiCloudEcsClient client;

    @BeforeEach
    void setUp() {
        CloudProperties props = new CloudProperties();
        props.setMode("huaweicloud");
        props.getHuaweicloud().setRegion("cn-north-4");
        client = new HuaweiCloudEcsClient(props, ecsClient);
    }

    @Test
    void listResizeFlavorsParsesVcpusRamAndDisabledFlags() {
        ListResizeFlavorsResponse resp = new ListResizeFlavorsResponse().withFlavors(List.of(
                new ListResizeFlavorsResult()
                        .withId("s6.large.2")
                        .withName("s6.large.2")
                        .withVcpus("2")
                        .withRam(4096)
                        .withOsFLVDISABLEDDisabled(false),
                new ListResizeFlavorsResult()
                        .withId("c6.xlarge.2")
                        .withName("c6.xlarge.2")
                        .withVcpus("4")
                        .withRam(8192)
                        .withOsFLVDISABLEDDisabled(true)
        ));
        when(ecsClient.listResizeFlavors(any(ListResizeFlavorsRequest.class))).thenReturn(resp);

        List<CloudEcsClient.ResizeFlavorCandidate> list = client.listResizeFlavors("srv-01", "s6.small.1");
        assertThat(list).hasSize(2);
        assertThat(list.get(0).flavorId()).isEqualTo("s6.large.2");
        assertThat(list.get(0).vcpu()).isEqualTo(2);
        assertThat(list.get(0).memoryGb()).isEqualTo(4);
        assertThat(list.get(0).disabled()).isFalse();
        assertThat(list.get(1).disabled()).isTrue();
    }

    @Test
    void resizeServerUsesResizePrePaidServerOptionAndPollsShowJobSuccess() {
        when(ecsClient.resizeServer(any(ResizeServerRequest.class)))
                .thenReturn(new ResizeServerResponse().withJobId("job-resize-01"));
        when(ecsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse().withStatus(ShowJobResponse.StatusEnum.SUCCESS));

        String jobId = client.resizeServer("srv-01", "c6.xlarge.2", "withStopServer");
        assertThat(jobId).isEqualTo("job-resize-01");

        ArgumentCaptor<ResizeServerRequest> captor = ArgumentCaptor.forClass(ResizeServerRequest.class);
        verify(ecsClient).resizeServer(captor.capture());
        assertThat(captor.getValue().getServerId()).isEqualTo("srv-01");
        assertThat(captor.getValue().getBody().getResize().getFlavorRef()).isEqualTo("c6.xlarge.2");
        assertThat(captor.getValue().getBody().getResize().getMode()).isEqualTo("withStopServer");
    }

    @Test
    void rebootServerSupportsSoftAndHardEnums() {
        when(ecsClient.batchRebootServers(any(BatchRebootServersRequest.class)))
                .thenReturn(new BatchRebootServersResponse().withJobId("job-reboot-01"));
        when(ecsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse().withStatus(ShowJobResponse.StatusEnum.SUCCESS));

        client.rebootServer("srv-01", "HARD");

        ArgumentCaptor<BatchRebootServersRequest> captor = ArgumentCaptor.forClass(BatchRebootServersRequest.class);
        verify(ecsClient).batchRebootServers(captor.capture());
        assertThat(captor.getValue().getBody().getReboot().getType())
                .isEqualTo(BatchRebootSeversOption.TypeEnum.HARD);
        assertThat(captor.getValue().getBody().getReboot().getServers().get(0).getId()).isEqualTo("srv-01");
    }

    @Test
    void reinstallAndChangeOsBuildExpectedMetadataAndSurfaceSubJobFailure() {
        String userDataB64 = Base64.getEncoder().encodeToString("#!/bin/bash\necho ok".getBytes());
        when(ecsClient.reinstallServerWithCloudInit(any(ReinstallServerWithCloudInitRequest.class)))
                .thenReturn(new ReinstallServerWithCloudInitResponse().withJobId("job-reinstall-01"));
        when(ecsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse().withStatus(ShowJobResponse.StatusEnum.SUCCESS));

        String reinstallJob = client.reinstallServerOs("srv-01", "PASSWORD", "ValidPass@2026", null, userDataB64);
        assertThat(reinstallJob).isEqualTo("job-reinstall-01");

        ArgumentCaptor<ReinstallServerWithCloudInitRequest> reinstallCaptor =
                ArgumentCaptor.forClass(ReinstallServerWithCloudInitRequest.class);
        verify(ecsClient).reinstallServerWithCloudInit(reinstallCaptor.capture());
        assertThat(reinstallCaptor.getValue().getBody().getOsReinstall().getAdminpass()).isEqualTo("ValidPass@2026");
        assertThat(reinstallCaptor.getValue().getBody().getOsReinstall().getMetadata().getUserData())
                .isEqualTo(userDataB64);

        // Now verify ChangeOS + subJob failure propagation
        when(ecsClient.changeServerOsWithCloudInit(any(ChangeServerOsWithCloudInitRequest.class)))
                .thenReturn(new ChangeServerOsWithCloudInitResponse().withJobId("job-change-fail"));
        SubJob subJob = new SubJob()
                .withStatus(SubJob.StatusEnum.FAIL)
                .withErrorCode("Ecs.0005")
                .withFailReason("Image not found in region")
                .withEntities(new SubJobEntities().withErrorcodeMessage("Insufficient stock for flavor"));
        ShowJobResponse failJob = new ShowJobResponse()
                .withStatus(ShowJobResponse.StatusEnum.FAIL)
                .withErrorCode("Ecs.0001")
                .withFailReason("Outer job fail")
                .withEntities(new JobEntities().withSubJobs(List.of(subJob)));
        when(ecsClient.showJob(any(ShowJobRequest.class))).thenReturn(failJob);

        assertThatThrownBy(() -> client.changeServerOs("srv-01", "img-bad", "KEYPAIR", null, "kp-cloud", userDataB64))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(ErrorCode.CLOUD_API_ERROR.getCode());
                    assertThat(be.getMessage())
                            .contains("切换操作系统失败")
                            .contains("Ecs.0005")
                            .contains("Image not found in region")
                            .contains("Insufficient stock for flavor");
                });
    }
}
