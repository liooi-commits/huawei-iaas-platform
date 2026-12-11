package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.huaweicloud.sdk.ims.v2.ImsClient;
import com.huaweicloud.sdk.ims.v2.model.CreateImageRequest;
import com.huaweicloud.sdk.ims.v2.model.CreateImageResponse;
import com.huaweicloud.sdk.ims.v2.model.GlanceDeleteImageRequest;
import com.huaweicloud.sdk.ims.v2.model.GlanceDeleteImageResponse;
import com.huaweicloud.sdk.ims.v2.model.JobEntities;
import com.huaweicloud.sdk.ims.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.ims.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.ims.v2.model.SubJobEntities;
import com.huaweicloud.sdk.ims.v2.model.SubJobResult;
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
class Phase11CHuaweiImsSdkTest {

    @Mock
    private ImsClient imsClient;

    private HuaweiCloudPrivateImageClient client;

    @BeforeEach
    void setUp() {
        CloudProperties props = new CloudProperties();
        props.setMode("huaweicloud");
        props.getHuaweicloud().setRegion("cn-north-4");
        client = new HuaweiCloudPrivateImageClient(props, imsClient);
    }

    @Test
    void createImageFromEcsExtractsImageIdFromShowJobAndSupportsSubJobFallback() {
        when(imsClient.createImage(any(CreateImageRequest.class)))
                .thenReturn(new CreateImageResponse().withJobId("ims-job-01"));
        when(imsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse()
                        .withStatus(ShowJobResponse.StatusEnum.SUCCESS)
                        .withEntities(new JobEntities().withImageId("ims-priv-001")));

        String imageId = client.createImageFromEcs("ecs-cloud-01", "golden-ubuntu", "base template");
        assertThat(imageId).isEqualTo("ims-priv-001");

        ArgumentCaptor<CreateImageRequest> reqCaptor = ArgumentCaptor.forClass(CreateImageRequest.class);
        verify(imsClient).createImage(reqCaptor.capture());
        assertThat(reqCaptor.getValue().getBody().getInstanceId()).isEqualTo("ecs-cloud-01");
        assertThat(reqCaptor.getValue().getBody().getName()).isEqualTo("golden-ubuntu");
        assertThat(reqCaptor.getValue().getBody().getDescription()).isEqualTo("base template");

        // SubJobEntities imageId fallback
        when(imsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse()
                        .withStatus(ShowJobResponse.StatusEnum.SUCCESS)
                        .withEntities(new JobEntities().withSubJobsResult(List.of(
                                new SubJobResult().withEntities(new SubJobEntities().withImageId("ims-sub-002"))
                        ))));
        assertThat(client.createImageFromEcs("ecs-cloud-01", "golden-sub", null)).isEqualTo("ims-sub-002");
    }

    @Test
    void createImageFailureTranslatesImsSubJobAndDeleteCallsGlanceDelete() {
        when(imsClient.createImage(any(CreateImageRequest.class)))
                .thenReturn(new CreateImageResponse().withJobId("ims-job-fail"));
        SubJobResult sub = new SubJobResult()
                .withStatus(SubJobResult.StatusEnum.FAIL)
                .withErrorCode("IMS.2001")
                .withFailReason("Instance system disk not ready");
        when(imsClient.showJob(any(ShowJobRequest.class)))
                .thenReturn(new ShowJobResponse()
                        .withStatus(ShowJobResponse.StatusEnum.FAIL)
                        .withErrorCode("IMS.0001")
                        .withEntities(new JobEntities()
                                .withAdditionErrorMsg("Please stop ECS first")
                                .withSubJobsResult(List.of(sub))));

        assertThatThrownBy(() -> client.createImageFromEcs("ecs-cloud-01", "bad-img", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(ErrorCode.CLOUD_API_ERROR.getCode());
                    assertThat(be.getMessage())
                            .contains("制作私有镜像失败")
                            .contains("IMS.2001")
                            .contains("Instance system disk not ready")
                            .contains("Please stop ECS first");
                });

        when(imsClient.glanceDeleteImage(any(GlanceDeleteImageRequest.class)))
                .thenReturn(new GlanceDeleteImageResponse());
        client.deletePrivateImage("ims-priv-001");

        ArgumentCaptor<GlanceDeleteImageRequest> delCaptor = ArgumentCaptor.forClass(GlanceDeleteImageRequest.class);
        verify(imsClient).glanceDeleteImage(delCaptor.capture());
        assertThat(delCaptor.getValue().getImageId()).isEqualTo("ims-priv-001");
    }
}
