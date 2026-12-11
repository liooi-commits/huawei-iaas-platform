package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.vo.AvailabilityZoneVO;
import com.biyelunwen.iaas.vo.FlavorOptionVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;
import com.huaweicloud.sdk.core.auth.BasicCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.Flavor;
import com.huaweicloud.sdk.ecs.v2.model.ListFlavorsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ListFlavorsResponse;
import com.huaweicloud.sdk.ecs.v2.model.NovaAvailabilityZone;
import com.huaweicloud.sdk.ecs.v2.model.NovaListAvailabilityZonesRequest;
import com.huaweicloud.sdk.ecs.v2.model.NovaListAvailabilityZonesResponse;
import com.huaweicloud.sdk.ecs.v2.region.EcsRegion;
import com.huaweicloud.sdk.ims.v2.ImsClient;
import com.huaweicloud.sdk.ims.v2.model.ImageInfo;
import com.huaweicloud.sdk.ims.v2.model.ListImagesRequest;
import com.huaweicloud.sdk.ims.v2.model.ListImagesResponse;
import com.huaweicloud.sdk.ims.v2.region.ImsRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudCatalogClient implements CloudCatalogClient {

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile EcsClient ecsClient;
    private volatile ImsClient imsClient;

    @Autowired
    public HuaweiCloudCatalogClient(CloudProperties cloudProperties,
                                    @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                    @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                    @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudCatalogClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudCatalogClient(CloudProperties cloudProperties, EcsClient ecsClient, ImsClient imsClient) {
        this(cloudProperties, null, null, null);
        this.ecsClient = ecsClient;
        this.imsClient = imsClient;
    }

    private <T> T call(String serviceName, String operation, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute(serviceName, operation, true, action);
        }
        return action.get();
    }

    private BasicCredentials buildCredentials() {
        CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
        String resolvedProjectId = cloudProjectResolver != null
                ? cloudProjectResolver.resolveProjectId()
                : hc.getProjectId();
        if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                || !StringUtils.hasText(resolvedProjectId)) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                    "华为云 AK/SK 或 ProjectId 未配置，无法查询云端资源目录");
        }
        return new BasicCredentials()
                .withAk(hc.getAk())
                .withSk(hc.getSk())
                .withProjectId(resolvedProjectId);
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

    private ImsClient getImsClient() {
        if (imsClient == null) {
            synchronized (this) {
                if (imsClient == null) {
                    imsClient = ImsClient.newBuilder()
                            .withCredential(buildCredentials())
                            .withRegion(ImsRegion.valueOf(cloudProperties.getHuaweicloud().getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return imsClient;
    }

    @Override
    public String probeConnectivity() {
        try {
            ListImagesRequest req = new ListImagesRequest()
                    .withImagetype(ListImagesRequest.ImagetypeEnum.GOLD)
                    .withStatus(ListImagesRequest.StatusEnum.ACTIVE)
                    .withLimit(1);
            ListImagesResponse resp = call("IMS", "probeConnectivity", () -> getImsClient().listImages(req));
            int count = resp != null && resp.getImages() != null ? resp.getImages().size() : 0;
            return "IMS 镜像服务 API 连通正常（探测样本数: " + count + "）";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("IMS 连通性探测失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 IMS SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<AvailabilityZoneVO> listAvailabilityZones() {
        try {
            NovaListAvailabilityZonesResponse resp = call("ECS", "novaListAvailabilityZones",
                    () -> getEcsClient().novaListAvailabilityZones(new NovaListAvailabilityZonesRequest()));
            List<NovaAvailabilityZone> zones = resp != null && resp.getAvailabilityZoneInfo() != null
                    ? resp.getAvailabilityZoneInfo()
                    : List.of();
            return zones.stream()
                    .filter(z -> StringUtils.hasText(z.getZoneName()))
                    .map(z -> new AvailabilityZoneVO(
                            z.getZoneName(),
                            z.getZoneName(),
                            z.getZoneState() == null || Boolean.TRUE.equals(z.getZoneState().getAvailable())
                    ))
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云可用区失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云可用区 SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<ImageOptionVO> listPublicImages() {
        try {
            int limit = Math.min(100, httpConfigFactory.getSyncPageSize());
            PaginationGuard.PaginatedResult<ImageInfo> paged = PaginationGuard.paginateWithSlices(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListImagesRequest req = new ListImagesRequest()
                                .withImagetype(ListImagesRequest.ImagetypeEnum.GOLD)
                                .withStatus(ListImagesRequest.StatusEnum.ACTIVE)
                                .withOsType(ListImagesRequest.OsTypeEnum.LINUX)
                                .withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListImagesResponse resp = call("IMS", "listImages", () -> getImsClient().listImages(req));
                        List<ImageInfo> items = resp != null && resp.getImages() != null ? resp.getImages() : List.of();
                        String nextMarker = resp != null && resp.getPageInfo() != null
                                ? resp.getPageInfo().getNextMarker()
                                : null;
                        Boolean hasMore = StringUtils.hasText(nextMarker) ? Boolean.TRUE : Boolean.FALSE;
                        return PaginationGuard.PageSlice.of(items, nextMarker, hasMore);
                    },
                    ImageInfo::getId
            );
            return paged.items().stream()
                    .filter(img -> StringUtils.hasText(img.getId()) && StringUtils.hasText(img.getName()))
                    .map(img -> new ImageOptionVO(
                            img.getId(),
                            img.getName(),
                            img.getOsType() != null ? img.getOsType().getValue() : "Linux",
                            img.getOsVersion(),
                            img.getMinDisk() != null && img.getMinDisk() > 0 ? img.getMinDisk() : 40,
                            "ims"
                    ))
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云公共镜像失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 IMS SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<FlavorOptionVO> listOfficialFlavors(String availabilityZone) {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<Flavor> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListFlavorsRequest req = new ListFlavorsRequest().withLimit(limit);
                        if (StringUtils.hasText(availabilityZone)) {
                            req.withAvailabilityZone(availabilityZone.trim());
                        }
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListFlavorsResponse resp = call("ECS", "listFlavors", () -> getEcsClient().listFlavors(req));
                        return resp != null && resp.getFlavors() != null ? resp.getFlavors() : List.of();
                    },
                    Flavor::getId
            );
            List<FlavorOptionVO> mapped = paged.items().stream()
                    .map(this::toFlavorOption)
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparingInt(FlavorOptionVO::getVcpu)
                            .thenComparingInt(FlavorOptionVO::getMemoryGb))
                    .limit(40)
                    .toList();
            if (!mapped.isEmpty()) {
                return mapped;
            }
            return fallbackPresetFlavors();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云规格目录失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 ECS 规格 SDK 异常: " + ex.getMessage());
        }
    }

    private FlavorOptionVO toFlavorOption(Flavor flavor) {
        if (flavor == null || !StringUtils.hasText(flavor.getId()) || !StringUtils.hasText(flavor.getVcpus())) {
            return null;
        }
        int vcpu;
        try {
            vcpu = Integer.parseInt(flavor.getVcpus().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
        int ramMb = flavor.getRam() != null ? flavor.getRam() : 0;
        if (vcpu < 1 || vcpu > 16 || ramMb < 1024 || ramMb > 65536) {
            return null;
        }
        int memoryGb = Math.max(1, ramMb / 1024);
        String id = flavor.getId();
        var preset = HuaweiFlavorCatalog.findByFlavorId(id);
        double price = preset.map(HuaweiFlavorCatalog.OfficialFlavor::hourlyPrice)
                .orElseGet(() -> HuaweiFlavorCatalog.computeHourlyCost(vcpu, memoryGb));
        String displayName = StringUtils.hasText(flavor.getName()) ? flavor.getName() : id;
        String desc = preset.map(HuaweiFlavorCatalog.OfficialFlavor::description)
                .orElse(vcpu + " vCPU / " + memoryGb + " GB · 华为云同步规格");
        return new FlavorOptionVO(id, displayName, vcpu, memoryGb, price, desc, "ecs");
    }

    private List<FlavorOptionVO> fallbackPresetFlavors() {
        return HuaweiFlavorCatalog.OFFICIAL_FLAVORS.stream()
                .map(f -> new FlavorOptionVO(
                        f.flavorId(), f.name(), f.vcpu(), f.memoryGb(), f.hourlyPrice(), f.description(), "catalog-fallback"))
                .toList();
    }
}
