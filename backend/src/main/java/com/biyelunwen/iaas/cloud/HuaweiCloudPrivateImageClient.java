package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.auth.BasicCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ims.v2.ImsClient;
import com.huaweicloud.sdk.ims.v2.model.CreateImageRequest;
import com.huaweicloud.sdk.ims.v2.model.CreateImageRequestBody;
import com.huaweicloud.sdk.ims.v2.model.CreateImageResponse;
import com.huaweicloud.sdk.ims.v2.model.GlanceDeleteImageRequest;
import com.huaweicloud.sdk.ims.v2.model.JobEntities;
import com.huaweicloud.sdk.ims.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.ims.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.ims.v2.model.SubJobResult;
import com.huaweicloud.sdk.ims.v2.region.ImsRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudPrivateImageClient implements CloudPrivateImageClient {

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile ImsClient imsClient;

    @Autowired
    public HuaweiCloudPrivateImageClient(CloudProperties cloudProperties,
                                         @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                         @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                         @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudPrivateImageClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudPrivateImageClient(CloudProperties cloudProperties, ImsClient imsClient) {
        this(cloudProperties, null, null, null);
        this.imsClient = imsClient;
    }

    private <T> T call(String operation, boolean readOnly, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("IMS", operation, readOnly, action);
        }
        return action.get();
    }

    private ImsClient getImsClient() {
        if (imsClient == null) {
            synchronized (this) {
                if (imsClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
                    String resolvedProjectId = cloudProjectResolver != null
                            ? cloudProjectResolver.resolveProjectId()
                            : hc.getProjectId();
                    if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                            || !StringUtils.hasText(resolvedProjectId)) {
                        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                                "华为云 AK/SK 或 ProjectId 未配置，无法调用真实 IMS 接口");
                    }
                    BasicCredentials credentials = new BasicCredentials()
                            .withAk(hc.getAk())
                            .withSk(hc.getSk())
                            .withProjectId(resolvedProjectId);
                    imsClient = ImsClient.newBuilder()
                            .withCredential(credentials)
                            .withRegion(ImsRegion.valueOf(hc.getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return imsClient;
    }

    @Override
    public String providerMode() {
        return "huaweicloud:" + cloudProperties.getHuaweicloud().getRegion();
    }

    @Override
    public String createImageFromEcs(String cloudServerId, String name, String description) {
        try {
            CreateImageRequestBody body = new CreateImageRequestBody()
                    .withInstanceId(cloudServerId)
                    .withName(name);
            if (StringUtils.hasText(description)) {
                body.withDescription(description.trim());
            }
            CreateImageRequest req = new CreateImageRequest().withBody(body);
            CreateImageResponse resp = call("createImage", false, () -> getImsClient().createImage(req));
            String jobId = resp != null ? resp.getJobId() : null;
            if (!StringUtils.hasText(jobId)) {
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建私有镜像未返回 jobId");
            }
            return waitForImageJob(jobId);
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("制作私有镜像失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 IMS SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public void deletePrivateImage(String cloudImageId) {
        try {
            GlanceDeleteImageRequest req = new GlanceDeleteImageRequest().withImageId(cloudImageId);
            call("glanceDeleteImage", false, () -> getImsClient().glanceDeleteImage(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除私有镜像失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除私有镜像异常: " + ex.getMessage());
        }
    }

    private String waitForImageJob(String jobId) {
        for (int i = 0; i < 30; i++) {
            ShowJobResponse job = call("showJob", true,
                    () -> getImsClient().showJob(new ShowJobRequest().withJobId(jobId)));
            if (job == null || job.getStatus() == null) {
                break;
            }
            if (ShowJobResponse.StatusEnum.SUCCESS.equals(job.getStatus())) {
                String imageId = extractImageId(job);
                if (StringUtils.hasText(imageId)) {
                    return imageId;
                }
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                        "华为云制作私有镜像成功但未解析到 imageId (jobId=" + jobId + ")");
            }
            if (ShowJobResponse.StatusEnum.FAIL.equals(job.getStatus())) {
                throw translateImsJobFailure(job);
            }
            if (i + 1 >= 30) {
                break;
            }
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "制作私有镜像等待云端异步任务被中断");
            }
        }
        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                "华为云制作私有镜像任务超时未完成 (jobId=" + jobId + ")");
    }

    private String extractImageId(ShowJobResponse job) {
        JobEntities entities = job.getEntities();
        if (entities == null) {
            return null;
        }
        if (StringUtils.hasText(entities.getImageId())) {
            return entities.getImageId();
        }
        if (entities.getSubJobsResult() != null) {
            for (SubJobResult sub : entities.getSubJobsResult()) {
                if (sub.getEntities() != null && StringUtils.hasText(sub.getEntities().getImageId())) {
                    return sub.getEntities().getImageId();
                }
            }
        }
        return null;
    }

    private BusinessException translateImsJobFailure(ShowJobResponse job) {
        String subCode = null;
        StringBuilder reasons = new StringBuilder();
        JobEntities entities = job.getEntities();
        if (entities != null && entities.getSubJobsResult() != null) {
            for (SubJobResult sub : entities.getSubJobsResult()) {
                boolean subFailed = SubJobResult.StatusEnum.FAIL.equals(sub.getStatus())
                        || StringUtils.hasText(sub.getErrorCode())
                        || StringUtils.hasText(sub.getFailReason());
                if (subFailed) {
                    if (!StringUtils.hasText(subCode) && StringUtils.hasText(sub.getErrorCode())) {
                        subCode = sub.getErrorCode();
                    }
                    appendPart(reasons, sub.getFailReason());
                }
            }
        }
        if (entities != null) {
            if (!StringUtils.hasText(subCode) && StringUtils.hasText(entities.getAdditionErrorCode())) {
                subCode = entities.getAdditionErrorCode();
            }
            appendPart(reasons, entities.getAdditionErrorMsg());
        }
        String effectiveCode = StringUtils.hasText(subCode) ? subCode : job.getErrorCode();
        if (reasons.length() == 0) {
            appendPart(reasons, job.getFailReason());
        }
        String finalReason = reasons.length() > 0 ? reasons.toString() : "云端镜像任务执行失败";
        return HuaweiCloudErrorTranslator.translateJobFailure("制作私有镜像失败", effectiveCode, finalReason);
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (!StringUtils.hasText(part)) {
            return;
        }
        String trimmed = part.trim();
        if (sb.indexOf(trimmed) >= 0) {
            return;
        }
        if (sb.length() > 0) {
            sb.append("；");
        }
        sb.append(trimmed);
    }
}
