package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.auth.BasicCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.AttachServerVolumeOption;
import com.huaweicloud.sdk.ecs.v2.model.AttachServerVolumeRequest;
import com.huaweicloud.sdk.ecs.v2.model.AttachServerVolumeRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.DetachServerVolumeRequest;
import com.huaweicloud.sdk.ecs.v2.region.EcsRegion;
import com.huaweicloud.sdk.evs.v2.EvsClient;
import com.huaweicloud.sdk.evs.v2.model.Attachment;
import com.huaweicloud.sdk.evs.v2.model.CreateSnapshotOption;
import com.huaweicloud.sdk.evs.v2.model.CreateSnapshotRequest;
import com.huaweicloud.sdk.evs.v2.model.CreateSnapshotRequestBody;
import com.huaweicloud.sdk.evs.v2.model.CreateSnapshotResponse;
import com.huaweicloud.sdk.evs.v2.model.CreateVolumeOption;
import com.huaweicloud.sdk.evs.v2.model.CreateVolumeRequest;
import com.huaweicloud.sdk.evs.v2.model.CreateVolumeRequestBody;
import com.huaweicloud.sdk.evs.v2.model.CreateVolumeResponse;
import com.huaweicloud.sdk.evs.v2.model.DeleteSnapshotRequest;
import com.huaweicloud.sdk.evs.v2.model.DeleteVolumeRequest;
import com.huaweicloud.sdk.evs.v2.model.ListVolumesRequest;
import com.huaweicloud.sdk.evs.v2.model.ListVolumesResponse;
import com.huaweicloud.sdk.evs.v2.model.OsExtend;
import com.huaweicloud.sdk.evs.v2.model.ResizeVolumeRequest;
import com.huaweicloud.sdk.evs.v2.model.ResizeVolumeRequestBody;
import com.huaweicloud.sdk.evs.v2.model.ResizeVolumeResponse;
import com.huaweicloud.sdk.evs.v2.model.RollbackSnapshotOption;
import com.huaweicloud.sdk.evs.v2.model.RollbackSnapshotRequest;
import com.huaweicloud.sdk.evs.v2.model.RollbackSnapshotRequestBody;
import com.huaweicloud.sdk.evs.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.evs.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.evs.v2.model.SubJob;
import com.huaweicloud.sdk.evs.v2.model.VolumeDetail;
import com.huaweicloud.sdk.evs.v2.region.EvsRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudEvsClient implements CloudEvsClient {

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile EvsClient evsClient;
    private volatile EcsClient ecsClient;

    @Autowired
    public HuaweiCloudEvsClient(CloudProperties cloudProperties,
                                @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudEvsClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudEvsClient(CloudProperties cloudProperties, EvsClient evsClient, EcsClient ecsClient) {
        this(cloudProperties, null, null, null);
        this.evsClient = evsClient;
        this.ecsClient = ecsClient;
    }

    private <T> T call(String operation, boolean readOnly, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("EVS", operation, readOnly, action);
        }
        return action.get();
    }

    @Override
    public String providerMode() {
        return "huaweicloud:" + cloudProperties.getHuaweicloud().getRegion();
    }

    @Override
    public String probeConnectivity() {
        try {
            ListVolumesResponse resp = call("probeConnectivity", true,
                    () -> getEvsClient().listVolumes(new ListVolumesRequest().withLimit(1)));
            int count = resp != null && resp.getVolumes() != null ? resp.getVolumes().size() : 0;
            return "EVS 云硬盘 API 连通正常（探测样本数: " + count + "）";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("EVS 连通性探测失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 EVS SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudVolumeSnapshot> listCloudVolumes() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<VolumeDetail> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListVolumesRequest req = new ListVolumesRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListVolumesResponse resp = call("listVolumes", true,
                                () -> getEvsClient().listVolumes(req));
                        return resp != null && resp.getVolumes() != null ? resp.getVolumes() : List.of();
                    },
                    VolumeDetail::getId
            );
            return paged.items().stream()
                    .filter(v -> StringUtils.hasText(v.getId()))
                    .map(v -> {
                        Attachment att = (v.getAttachments() != null && !v.getAttachments().isEmpty())
                                ? v.getAttachments().get(0)
                                : null;
                        String status = mapEvsStatus(v.getStatus());
                        return new CloudVolumeSnapshot(
                                v.getId(),
                                StringUtils.hasText(v.getName()) ? v.getName() : v.getId(),
                                StringUtils.hasText(v.getVolumeType()) ? v.getVolumeType().toUpperCase() : "GPSSD",
                                v.getSize() != null ? v.getSize() : 40,
                                StringUtils.hasText(v.getAvailabilityZone())
                                        ? v.getAvailabilityZone()
                                        : cloudProperties.getHuaweicloud().getRegion() + "a",
                                status,
                                att != null ? att.getServerId() : null,
                                att != null ? att.getDevice() : null
                        );
                    })
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云 EVS 云硬盘列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询云硬盘 SDK 异常: " + ex.getMessage());
        }
    }

    private String mapEvsStatus(String cloudStatus) {
        if (!StringUtils.hasText(cloudStatus)) {
            return "AVAILABLE";
        }
        return switch (cloudStatus.trim().toLowerCase()) {
            case "available" -> "AVAILABLE";
            case "in-use" -> "IN_USE";
            case "creating" -> "CREATING";
            case "deleting" -> "DELETING";
            case "error" -> "ERROR";
            default -> cloudStatus.trim().toUpperCase();
        };
    }

    private BasicCredentials buildCredentials() {
        CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
        String resolvedProjectId = cloudProjectResolver != null
                ? cloudProjectResolver.resolveProjectId()
                : hc.getProjectId();
        if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                || !StringUtils.hasText(resolvedProjectId)) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                    "华为云 AK/SK 或 ProjectId 未配置，无法调用真实 EVS 接口");
        }
        return new BasicCredentials()
                .withAk(hc.getAk())
                .withSk(hc.getSk())
                .withProjectId(resolvedProjectId);
    }

    private EvsClient getEvsClient() {
        if (evsClient == null) {
            synchronized (this) {
                if (evsClient == null) {
                    evsClient = EvsClient.newBuilder()
                            .withCredential(buildCredentials())
                            .withRegion(EvsRegion.valueOf(cloudProperties.getHuaweicloud().getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return evsClient;
    }

    private EcsClient getEcsClient() {
        if (ecsClient == null) {
            synchronized (this) {
                if (ecsClient == null) {
                    ecsClient = EcsClient.newBuilder()
                            .withCredential(buildCredentials())
                            .withRegion(EcsRegion.valueOf(cloudProperties.getHuaweicloud().getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return ecsClient;
    }

    @Override
    public String createVolume(EvsCreateSpec spec) {
        try {
            CreateVolumeOption option = new CreateVolumeOption()
                    .withName(spec.volumeName())
                    .withSize(spec.sizeGb())
                    .withVolumeType(CreateVolumeOption.VolumeTypeEnum.fromValue(spec.volumeType()))
                    .withAvailabilityZone(spec.availabilityZone());

            CreateVolumeRequest req = new CreateVolumeRequest()
                    .withBody(new CreateVolumeRequestBody().withVolume(option));
            CreateVolumeResponse resp = call("createVolume", false, () -> getEvsClient().createVolume(req));
            if (resp != null && resp.getVolumeIds() != null && !resp.getVolumeIds().isEmpty()) {
                return resp.getVolumeIds().get(0);
            }
            String jobId = resp != null ? resp.getJobId() : null;
            if (StringUtils.hasText(jobId)) {
                return waitForVolumeJob(jobId);
            }
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建云硬盘未返回 volumeId 或 jobId");
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建云硬盘失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 EVS SDK 异常: " + ex.getMessage());
        }
    }

    private String waitForVolumeJob(String jobId) {
        ShowJobResponse job = pollEvsJob(jobId, "华为云创建云硬盘失败", 15);
        String volumeId = extractVolumeId(job);
        if (StringUtils.hasText(volumeId)) {
            return volumeId;
        }
        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                "华为云创建云硬盘任务未解析到 volumeId (jobId=" + jobId + ")");
    }

    private ShowJobResponse pollEvsJob(String jobId, String actionPrefix, int maxAttempts) {
        for (int i = 0; i < maxAttempts; i++) {
            ShowJobResponse job = call("showJob", true,
                    () -> getEvsClient().showJob(new ShowJobRequest().withJobId(jobId)));
            if (job == null || job.getStatus() == null) {
                break;
            }
            if (ShowJobResponse.StatusEnum.SUCCESS.equals(job.getStatus())) {
                return job;
            }
            if (ShowJobResponse.StatusEnum.FAIL.equals(job.getStatus())) {
                throw translateEvsJobFailure(actionPrefix, job);
            }
            if (i + 1 >= maxAttempts) {
                break;
            }
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR, actionPrefix + "（等待云端异步任务被中断）");
            }
        }
        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                actionPrefix + "（云端异步任务超时未完成，jobId=" + jobId + "）");
    }

    private BusinessException translateEvsJobFailure(String actionPrefix, ShowJobResponse job) {
        String subCode = null;
        StringBuilder subReasons = new StringBuilder();
        if (job.getEntities() != null && job.getEntities().getSubJobs() != null) {
            for (SubJob sub : job.getEntities().getSubJobs()) {
                boolean subFailed = SubJob.StatusEnum.FAIL.equals(sub.getStatus())
                        || StringUtils.hasText(sub.getErrorCode())
                        || StringUtils.hasText(sub.getFailReason());
                if (subFailed) {
                    if (!StringUtils.hasText(subCode) && StringUtils.hasText(sub.getErrorCode())) {
                        subCode = sub.getErrorCode();
                    }
                    if (StringUtils.hasText(sub.getFailReason())) {
                        if (subReasons.length() > 0) subReasons.append("；");
                        subReasons.append(sub.getFailReason().trim());
                    }
                }
            }
        }
        String effectiveCode = StringUtils.hasText(subCode) ? subCode : job.getErrorCode();
        String reason = subReasons.length() > 0
                ? subReasons.toString()
                : (StringUtils.hasText(job.getFailReason()) ? job.getFailReason().trim() : "云端任务执行失败");
        return HuaweiCloudErrorTranslator.translateJobFailure(actionPrefix, effectiveCode, reason);
    }

    private String extractVolumeId(ShowJobResponse job) {
        if (job.getEntities() == null) {
            return null;
        }
        if (StringUtils.hasText(job.getEntities().getVolumeId())) {
            return job.getEntities().getVolumeId();
        }
        if (job.getEntities().getSubJobs() != null) {
            for (SubJob sub : job.getEntities().getSubJobs()) {
                if (sub.getEntities() != null && StringUtils.hasText(sub.getEntities().getVolumeId())) {
                    return sub.getEntities().getVolumeId();
                }
            }
        }
        return null;
    }

    @Override
    public void attachVolume(String cloudVolumeId, String cloudServerId, String deviceName) {
        try {
            AttachServerVolumeOption option = new AttachServerVolumeOption()
                    .withVolumeId(cloudVolumeId);
            if (StringUtils.hasText(deviceName)) {
                option.withDevice(deviceName);
            }
            AttachServerVolumeRequest req = new AttachServerVolumeRequest()
                    .withServerId(cloudServerId)
                    .withBody(new AttachServerVolumeRequestBody().withVolumeAttachment(option));
            call("attachServerVolume", false, () -> getEcsClient().attachServerVolume(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("挂载云硬盘失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云挂载云硬盘异常: " + ex.getMessage());
        }
    }

    @Override
    public void detachVolume(String cloudVolumeId, String cloudServerId) {
        try {
            DetachServerVolumeRequest req = new DetachServerVolumeRequest()
                    .withServerId(cloudServerId)
                    .withVolumeId(cloudVolumeId);
            call("detachServerVolume", false, () -> getEcsClient().detachServerVolume(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("卸载云硬盘失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云卸载云硬盘异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteVolume(String cloudVolumeId) {
        try {
            call("deleteVolume", false,
                    () -> getEvsClient().deleteVolume(new DeleteVolumeRequest().withVolumeId(cloudVolumeId)));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除云硬盘失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除云硬盘异常: " + ex.getMessage());
        }
    }

    @Override
    public void resizeVolume(String cloudVolumeId, int newSizeGb) {
        try {
            ResizeVolumeRequest req = new ResizeVolumeRequest()
                    .withVolumeId(cloudVolumeId)
                    .withBody(new ResizeVolumeRequestBody()
                            .withOsExtend(new OsExtend().withNewSize(newSizeGb)));
            ResizeVolumeResponse resp = call("resizeVolume", false, () -> getEvsClient().resizeVolume(req));
            if (resp != null && StringUtils.hasText(resp.getJobId())) {
                pollEvsJob(resp.getJobId(), "云硬盘扩容失败", 20);
            }
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("云硬盘扩容失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云扩容云硬盘异常: " + ex.getMessage());
        }
    }

    @Override
    public String createSnapshot(String cloudVolumeId, String name, String description, boolean force) {
        try {
            CreateSnapshotOption option = new CreateSnapshotOption()
                    .withVolumeId(cloudVolumeId)
                    .withName(name)
                    .withForce(force);
            if (StringUtils.hasText(description)) {
                option.withDescription(description.trim());
            }
            CreateSnapshotRequest req = new CreateSnapshotRequest()
                    .withBody(new CreateSnapshotRequestBody().withSnapshot(option));
            CreateSnapshotResponse resp = call("createSnapshot", false, () -> getEvsClient().createSnapshot(req));
            String snapshotId = (resp != null && resp.getSnapshot() != null)
                    ? resp.getSnapshot().getId()
                    : null;
            if (!StringUtils.hasText(snapshotId)) {
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建快照未返回 snapshotId");
            }
            return snapshotId;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建云硬盘快照失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建快照异常: " + ex.getMessage());
        }
    }

    @Override
    public void rollbackSnapshot(String cloudSnapshotId, String cloudVolumeId) {
        try {
            RollbackSnapshotRequest req = new RollbackSnapshotRequest()
                    .withSnapshotId(cloudSnapshotId)
                    .withBody(new RollbackSnapshotRequestBody()
                            .withRollback(new RollbackSnapshotOption().withVolumeId(cloudVolumeId)));
            call("rollbackSnapshot", false, () -> getEvsClient().rollbackSnapshot(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("回滚云硬盘快照失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云回滚快照异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteSnapshot(String cloudSnapshotId) {
        try {
            call("deleteSnapshot", false,
                    () -> getEvsClient().deleteSnapshot(new DeleteSnapshotRequest().withSnapshotId(cloudSnapshotId)));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除云硬盘快照失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除快照异常: " + ex.getMessage());
        }
    }
}
