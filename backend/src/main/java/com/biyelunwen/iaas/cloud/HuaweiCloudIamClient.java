package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.auth.GlobalCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.core.region.Region;
import com.huaweicloud.sdk.iam.v3.IamClient;
import com.huaweicloud.sdk.iam.v3.model.KeystoneListProjectsRequest;
import com.huaweicloud.sdk.iam.v3.model.KeystoneListProjectsResponse;
import com.huaweicloud.sdk.iam.v3.model.ProjectResult;
import com.huaweicloud.sdk.iam.v3.region.IamRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudIamClient implements CloudIamClient {

    private final CloudProperties cloudProperties;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile IamClient iamClient;

    @Autowired
    public HuaweiCloudIamClient(CloudProperties cloudProperties,
                                @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudIamClient(CloudProperties cloudProperties) {
        this(cloudProperties, (HuaweiCloudHttpConfigFactory) null, null);
    }

    HuaweiCloudIamClient(CloudProperties cloudProperties, IamClient iamClient, CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.httpConfigFactory = new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
        this.iamClient = iamClient;
    }

    @Override
    public List<CloudProjectInfo> listProjects() {
        try {
            KeystoneListProjectsRequest req = new KeystoneListProjectsRequest().withEnabled(true);
            KeystoneListProjectsResponse resp = call("keystoneListProjects", () -> getClient().keystoneListProjects(req));
            List<ProjectResult> projects = resp != null && resp.getProjects() != null ? resp.getProjects() : List.of();
            return projects.stream()
                    .filter(p -> StringUtils.hasText(p.getId()) && StringUtils.hasText(p.getName()))
                    .filter(p -> !Boolean.TRUE.equals(p.getIsDomain()))
                    .filter(p -> p.getEnabled() == null || Boolean.TRUE.equals(p.getEnabled()))
                    .map(p -> new CloudProjectInfo(
                            p.getId().trim(),
                            p.getName().trim(),
                            p.getDomainId(),
                            true
                    ))
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云 IAM 项目列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 IAM SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public String probeConnectivity() {
        try {
            KeystoneListProjectsRequest req = new KeystoneListProjectsRequest()
                    .withEnabled(true)
                    .withPerPage(50);
            KeystoneListProjectsResponse resp = call("probeConnectivity", () -> getClient().keystoneListProjects(req));
            long count = resp != null && resp.getProjects() != null
                    ? resp.getProjects().stream()
                    .filter(p -> !Boolean.TRUE.equals(p.getIsDomain()))
                    .filter(p -> p.getEnabled() == null || Boolean.TRUE.equals(p.getEnabled()))
                    .count()
                    : 0L;
            return "IAM 身份与项目 API 连通正常（已发现启用项目: " + count + "）";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("IAM 连通性探测失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 IAM SDK 异常: " + ex.getMessage());
        }
    }

    private <T> T call(String operation, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("IAM", operation, true, action);
        }
        return action.get();
    }

    private IamClient getClient() {
        if (iamClient == null) {
            synchronized (this) {
                if (iamClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties != null ? cloudProperties.getHuaweicloud() : null;
                    if (hc == null || isMissingOrPlaceholder(hc.getAk()) || isMissingOrPlaceholder(hc.getSk())) {
                        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                                "华为云 AK/SK 未配置，无法调用真实 IAM 接口");
                    }
                    GlobalCredentials credentials = new GlobalCredentials()
                            .withAk(hc.getAk().trim())
                            .withSk(hc.getSk().trim());
                    Region region = resolveIamRegion(hc.getRegion());
                    iamClient = IamClient.newBuilder()
                            .withCredential(credentials)
                            .withRegion(region)
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return iamClient;
    }

    private Region resolveIamRegion(String regionId) {
        if (StringUtils.hasText(regionId)) {
            try {
                return IamRegion.valueOf(regionId.trim());
            } catch (IllegalArgumentException ignored) {
                // Fallback to CN_NORTH_4 if region constant is unavailable in IAM table
            }
        }
        return IamRegion.CN_NORTH_4;
    }

    private boolean isMissingOrPlaceholder(String value) {
        if (!StringUtils.hasText(value)) {
            return true;
        }
        String lower = value.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("<")
                || lower.startsWith("replace")
                || lower.contains("your-")
                || lower.contains("change_me")
                || lower.contains("placeholder")
                || lower.equals("mock-ak")
                || lower.equals("mock-sk");
    }
}
