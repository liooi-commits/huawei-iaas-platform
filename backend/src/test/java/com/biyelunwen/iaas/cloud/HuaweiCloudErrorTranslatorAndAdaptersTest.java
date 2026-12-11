package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.BatchCreateServerTagsRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchDeleteServerTagsRequest;
import com.huaweicloud.sdk.ecs.v2.model.CreateServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.CreateServersResponse;
import com.huaweicloud.sdk.ecs.v2.model.DeleteServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.DeleteServersResponse;
import com.huaweicloud.sdk.ecs.v2.model.JobEntities;
import com.huaweicloud.sdk.ecs.v2.model.ServerDetail;
import com.huaweicloud.sdk.ecs.v2.model.ServerTag;
import com.huaweicloud.sdk.ecs.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerResponse;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerTagsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerTagsResponse;
import com.huaweicloud.sdk.ecs.v2.model.SubJob;
import com.huaweicloud.sdk.ecs.v2.model.SubJobEntities;
import com.huaweicloud.sdk.eip.v2.EipClient;
import com.huaweicloud.sdk.evs.v2.EvsClient;
import com.huaweicloud.sdk.evs.v2.model.CreateVolumeRequest;
import com.huaweicloud.sdk.evs.v2.model.CreateVolumeResponse;
import com.huaweicloud.sdk.vpc.v2.VpcClient;
import com.obs.services.ObsClient;
import com.obs.services.exception.ObsException;
import com.obs.services.model.AccessControlList;
import com.obs.services.model.CreateBucketRequest;
import com.obs.services.model.StorageClassEnum;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HuaweiCloudErrorTranslatorAndAdaptersTest {

    @Test
    void errorTranslatorMapsCommonHuaweiCloudStatusCodesToChineseMessages() {
        ServiceResponseException e401 = mock(ServiceResponseException.class);
        when(e401.getHttpStatusCode()).thenReturn(401);
        when(e401.getErrorCode()).thenReturn("APIGW.0301");
        when(e401.getErrorMsg()).thenReturn("Invalid AK");
        assertThat(HuaweiCloudErrorTranslator.translate("创建主机失败", e401).getMessage())
                .contains("AK/SK 鉴权失败");

        ServiceResponseException e403 = mock(ServiceResponseException.class);
        when(e403.getHttpStatusCode()).thenReturn(403);
        when(e403.getErrorCode()).thenReturn("AccessDenied");
        when(e403.getErrorMsg()).thenReturn("Policy denies ecs:servers:create");
        assertThat(HuaweiCloudErrorTranslator.translate("创建主机失败", e403).getMessage())
                .contains("IAM 子账号缺少对应云服务操作权限");

        ServiceResponseException e404 = mock(ServiceResponseException.class);
        when(e404.getHttpStatusCode()).thenReturn(404);
        when(e404.getErrorCode()).thenReturn("Ecs.0004");
        when(e404.getErrorMsg()).thenReturn("Project not found in region");
        assertThat(HuaweiCloudErrorTranslator.translate("查询主机失败", e404).getMessage())
                .contains("Project ID 与 Region 不匹配或云端目标资源不存在");

        ServiceResponseException e429 = mock(ServiceResponseException.class);
        when(e429.getHttpStatusCode()).thenReturn(429);
        when(e429.getErrorCode()).thenReturn("APIGW.0308");
        when(e429.getErrorMsg()).thenReturn("Too Many Requests");
        assertThat(HuaweiCloudErrorTranslator.translate("查询监控失败", e429).getMessage())
                .contains("限流");

        ObsException obs403 = mock(ObsException.class);
        when(obs403.getResponseCode()).thenReturn(403);
        when(obs403.getErrorCode()).thenReturn("AccessDenied");
        when(obs403.getErrorMessage()).thenReturn("Access Denied");
        assertThat(HuaweiCloudErrorTranslator.translateObs("OBS 上传失败", obs403).getMessage())
                .contains("IAM 子账号缺少对应云服务操作权限");
    }

    @Test
    void evsClientResolvesRealVolumeIdFromShowJobInsteadOfReturningJobId() {
        EvsClient evsClient = mock(EvsClient.class);
        EcsClient ecsClient = mock(EcsClient.class);
        HuaweiCloudEvsClient client = new HuaweiCloudEvsClient(new CloudProperties(), evsClient, ecsClient);

        CreateVolumeResponse createResp = new CreateVolumeResponse().withJobId("evs-job-999");
        when(evsClient.createVolume(any(CreateVolumeRequest.class))).thenReturn(createResp);

        com.huaweicloud.sdk.evs.v2.model.ShowJobResponse jobResp =
                new com.huaweicloud.sdk.evs.v2.model.ShowJobResponse()
                        .withStatus(com.huaweicloud.sdk.evs.v2.model.ShowJobResponse.StatusEnum.SUCCESS)
                        .withEntities(new com.huaweicloud.sdk.evs.v2.model.JobEntities()
                                .withVolumeId("vol-uuid-real-001"));
        when(evsClient.showJob(any(com.huaweicloud.sdk.evs.v2.model.ShowJobRequest.class))).thenReturn(jobResp);

        String volumeId = client.createVolume(new CloudEvsClient.EvsCreateSpec("disk-a", "GPSSD", 50, "cn-north-4a"));
        assertThat(volumeId).isEqualTo("vol-uuid-real-001");
    }

    @Test
    void obsClientConfiguresStorageClassAndAclAndNetworkClientRejectsDenyRule() {
        ObsClient obsClient = mock(ObsClient.class);
        HuaweiCloudObsClient obsAdapter = new HuaweiCloudObsClient(new CloudProperties(), obsClient);
        obsAdapter.createBucket("demo-bucket", "cn-north-4", "WARM", "PUBLIC_READ");

        ArgumentCaptor<CreateBucketRequest> bucketCaptor = ArgumentCaptor.forClass(CreateBucketRequest.class);
        verify(obsClient).createBucket(bucketCaptor.capture());
        assertThat(bucketCaptor.getValue().getBucketStorageClass()).isEqualTo(StorageClassEnum.WARM);
        assertThat(bucketCaptor.getValue().getAcl()).isEqualTo(AccessControlList.REST_CANNED_PUBLIC_READ);

        HuaweiCloudNetworkClient netAdapter = new HuaweiCloudNetworkClient(
                new CloudProperties(), mock(VpcClient.class), mock(EipClient.class));
        assertThatThrownBy(() -> netAdapter.createSecurityGroupRule(
                new CloudNetworkClient.SgRuleSpec("sg-uuid-1", "ingress", "IPv4", "tcp", "22", "0.0.0.0/0", "deny")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    @Test
    void ecsClientPassesAzAndTagsExtractsSubJobServerIdAndSyncsTags() {
        EcsClient ecsSdk = mock(EcsClient.class);
        HuaweiCloudEcsClient ecsAdapter = new HuaweiCloudEcsClient(new CloudProperties(), ecsSdk);

        when(ecsSdk.createServers(any(CreateServersRequest.class)))
                .thenReturn(new CreateServersResponse().withJobId("ecs-job-100"));
        when(ecsSdk.showJob(any(ShowJobRequest.class))).thenReturn(
                new ShowJobResponse()
                        .withStatus(ShowJobResponse.StatusEnum.SUCCESS)
                        .withEntities(new JobEntities().withSubJobs(List.of(
                                new SubJob().withEntities(new SubJobEntities().withServerId("srv-uuid-100"))
                        )))
        );
        when(ecsSdk.showServer(any(ShowServerRequest.class))).thenReturn(
                new ShowServerResponse().withServer(new ServerDetail().withStatus("ACTIVE"))
        );

        CloudEcsClient.EcsCreateSpec spec = new CloudEcsClient.EcsCreateSpec(
                "ecs-real-1", "cn-north-4", "s6.small.1", "img-uuid-1",
                "LabPass@2026", "vpc-uuid-1", "subnet-uuid-1", 40, "GPSSD",
                null, "sg-uuid-1", null, "PASSWORD", false, 5,
                "cn-north-4b", Map.of("env", "prod")
        );
        CloudEcsClient.EcsCreateOutcome outcome = ecsAdapter.createInstance(spec);
        assertThat(outcome.cloudInstanceId()).isEqualTo("srv-uuid-100");
        assertThat(outcome.status()).isEqualTo("RUNNING");

        ArgumentCaptor<CreateServersRequest> reqCaptor = ArgumentCaptor.forClass(CreateServersRequest.class);
        verify(ecsSdk).createServers(reqCaptor.capture());
        assertThat(reqCaptor.getValue().getBody().getServer().getAvailabilityZone()).isEqualTo("cn-north-4b");
        assertThat(reqCaptor.getValue().getBody().getServer().getServerTags())
                .hasSize(1)
                .anyMatch(t -> "env".equals(t.getKey()) && "prod".equals(t.getValue()));

        // Tag sync: old tag deleted, new tag added
        when(ecsSdk.showServerTags(any(ShowServerTagsRequest.class))).thenReturn(
                new ShowServerTagsResponse().withTags(List.of(new ServerTag().withKey("old").withValue("v1")))
        );
        ecsAdapter.syncInstanceTags("srv-uuid-100", Map.of("env", "staging"));
        verify(ecsSdk).batchDeleteServerTags(any(BatchDeleteServerTagsRequest.class));
        verify(ecsSdk).batchCreateServerTags(any(BatchCreateServerTagsRequest.class));

        // Delete polls job
        when(ecsSdk.deleteServers(any(DeleteServersRequest.class)))
                .thenReturn(new DeleteServersResponse().withJobId("del-job-1"));
        ecsAdapter.deleteInstance("srv-uuid-100");
        verify(ecsSdk, org.mockito.Mockito.times(2)).showJob(any(ShowJobRequest.class));
    }
}
