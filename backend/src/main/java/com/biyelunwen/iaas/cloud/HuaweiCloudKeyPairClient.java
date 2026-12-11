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
import com.huaweicloud.sdk.ecs.v2.model.NovaCreateKeypairOption;
import com.huaweicloud.sdk.ecs.v2.model.NovaCreateKeypairRequest;
import com.huaweicloud.sdk.ecs.v2.model.NovaCreateKeypairRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.NovaDeleteKeypairRequest;
import com.huaweicloud.sdk.ecs.v2.model.NovaListKeypairsRequest;
import com.huaweicloud.sdk.ecs.v2.model.NovaListKeypairsResponse;
import com.huaweicloud.sdk.ecs.v2.model.NovaListKeypairsResult;
import com.huaweicloud.sdk.ecs.v2.model.NovaSimpleKeypair;
import com.huaweicloud.sdk.ecs.v2.region.EcsRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudKeyPairClient implements CloudKeyPairClient {

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile EcsClient ecsClient;

    @Autowired
    public HuaweiCloudKeyPairClient(CloudProperties cloudProperties,
                                    @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                    @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                    @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudKeyPairClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudKeyPairClient(CloudProperties cloudProperties, EcsClient ecsClient) {
        this(cloudProperties, null, null, null);
        this.ecsClient = ecsClient;
    }

    private <T> T call(String operation, boolean readOnly, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("ECS", operation, readOnly, action);
        }
        return action.get();
    }

    private EcsClient getClient() {
        if (ecsClient == null) {
            synchronized (this) {
                if (ecsClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
                    String resolvedProjectId = cloudProjectResolver != null
                            ? cloudProjectResolver.resolveProjectId()
                            : hc.getProjectId();
                    if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                            || !StringUtils.hasText(resolvedProjectId)) {
                        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                                "华为云 AK/SK 或 ProjectId 未配置，无法调用真实密钥对接口");
                    }
                    BasicCredentials credentials = new BasicCredentials()
                            .withAk(hc.getAk())
                            .withSk(hc.getSk())
                            .withProjectId(resolvedProjectId);
                    ecsClient = EcsClient.newBuilder()
                            .withCredential(credentials)
                            .withRegion(EcsRegion.valueOf(hc.getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return ecsClient;
    }

    @Override
    public void registerPublicKey(String cloudKeypairName, String publicKey) {
        try {
            NovaCreateKeypairRequest req = new NovaCreateKeypairRequest()
                    .withBody(new NovaCreateKeypairRequestBody()
                            .withKeypair(new NovaCreateKeypairOption()
                                    .withName(cloudKeypairName)
                                    .withType(NovaCreateKeypairOption.TypeEnum.SSH)
                                    .withPublicKey(publicKey)));
            call("novaCreateKeypair", false, () -> getClient().novaCreateKeypair(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建华为云密钥对失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云密钥对 SDK 调用异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteKeyPair(String cloudKeypairName) {
        try {
            NovaDeleteKeypairRequest req = new NovaDeleteKeypairRequest()
                    .withKeypairName(cloudKeypairName);
            call("novaDeleteKeypair", false, () -> getClient().novaDeleteKeypair(req));
        } catch (ServiceResponseException ex) {
            if (ex.getHttpStatusCode() == 404) {
                return;
            }
            throw HuaweiCloudErrorTranslator.translate("删除华为云密钥对失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除密钥对 SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudKeyPairSnapshot> listCloudKeyPairs() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<NovaListKeypairsResult> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        NovaListKeypairsRequest req = new NovaListKeypairsRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        NovaListKeypairsResponse resp = call("novaListKeypairs", true,
                                () -> getClient().novaListKeypairs(req));
                        return resp != null && resp.getKeypairs() != null ? resp.getKeypairs() : List.of();
                    },
                    item -> item.getKeypair() != null ? item.getKeypair().getName() : null
            );
            List<CloudKeyPairSnapshot> result = new ArrayList<>();
            for (NovaListKeypairsResult item : paged.items()) {
                NovaSimpleKeypair kp = item.getKeypair();
                if (kp != null && StringUtils.hasText(kp.getName())) {
                    result.add(new CloudKeyPairSnapshot(
                            kp.getName(),
                            "RSA",
                            StringUtils.hasText(kp.getPublicKey()) ? kp.getPublicKey() : "",
                            StringUtils.hasText(kp.getFingerprint()) ? kp.getFingerprint() : "cloud-fingerprint"
                    ));
                }
            }
            return result;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云密钥对列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询密钥对列表 SDK 异常: " + ex.getMessage());
        }
    }
}
