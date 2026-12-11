package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.cloud.CloudPricingClient;
import com.biyelunwen.iaas.cloud.CloudPricingClient.PriceQuoteResult;
import com.biyelunwen.iaas.cloud.MockCloudPricingClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.CostEstimateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog.OfficialFlavor;
import com.biyelunwen.iaas.vo.CostEstimateVO;
import com.biyelunwen.iaas.vo.CostOverviewVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
public class CostAnalyticsService {

    private static final String LIVE_BSS_NOTE = "已对接华为云费用中心按需实时询价（按小时计费，实际账单以控制台为准）";
    private static final String MOCK_REF_NOTE = "当前处于 Mock 沙箱模式，按华为云公开按需参考单价估算";
    private static final String FALLBACK_REF_NOTE = "部分或全部资源已自动降级为华为云公开按需参考单价估算（实际账单以控制台为准）";
    private static final String EMPTY_OVERVIEW_HW_NOTE = "当前暂无活跃计费云资源，默认按华为云参考计价口径展示";

    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final CloudEipMapper cloudEipMapper;
    private final CloudProperties cloudProperties;
    private final CloudPricingService cloudPricingService;

    public CostAnalyticsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                                CloudEvsVolumeMapper cloudEvsVolumeMapper,
                                CloudEipMapper cloudEipMapper,
                                CloudProperties cloudProperties) {
        this(
                cloudEcsInstanceMapper,
                cloudEvsVolumeMapper,
                cloudEipMapper,
                cloudProperties,
                new CloudPricingService(new MockCloudPricingClient(), cloudProperties)
        );
    }

    @Autowired
    public CostAnalyticsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                                CloudEvsVolumeMapper cloudEvsVolumeMapper,
                                CloudEipMapper cloudEipMapper,
                                CloudProperties cloudProperties,
                                CloudPricingService cloudPricingService) {
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.cloudEvsVolumeMapper = cloudEvsVolumeMapper;
        this.cloudEipMapper = cloudEipMapper;
        this.cloudProperties = cloudProperties;
        this.cloudPricingService = cloudPricingService;
    }

    public CostEstimateVO estimateCost(CostEstimateRequest request) {
        int vcpu = request.getVcpu();
        int memoryGb = request.getMemoryGb();
        if (!HuaweiFlavorCatalog.VCPU_OPTIONS.contains(vcpu)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的 vCPU 核数: " + vcpu + "，可选值 " + HuaweiFlavorCatalog.VCPU_OPTIONS);
        }
        if (!HuaweiFlavorCatalog.MEMORY_OPTIONS.contains(memoryGb)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的内存容量: " + memoryGb + " GB，可选值 " + HuaweiFlavorCatalog.MEMORY_OPTIONS);
        }
        int diskGb = request.getSystemDiskGb() != null
                ? request.getSystemDiskGb()
                : HuaweiFlavorCatalog.MIN_SYSTEM_DISK_GB;
        if (diskGb < HuaweiFlavorCatalog.MIN_SYSTEM_DISK_GB || diskGb > HuaweiFlavorCatalog.MAX_SYSTEM_DISK_GB) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "系统盘容量必须在 40~200 GB 之间");
        }
        String diskType = StringUtils.hasText(request.getSystemDiskType())
                ? request.getSystemDiskType().trim().toUpperCase()
                : "GPSSD";
        if (!HuaweiFlavorCatalog.DISK_TYPE_SET.contains(diskType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的系统盘类型: " + diskType + "，仅支持 " + HuaweiFlavorCatalog.DISK_TYPES);
        }

        String cloudMode = resolveCloudMode();
        boolean huaweicloudMode = "huaweicloud".equalsIgnoreCase(cloudMode);

        Optional<OfficialFlavor> exact = HuaweiFlavorCatalog.findExactOfficial(vcpu, memoryGb);
        String resolvedFlavor;
        int resolvedVcpu = vcpu;
        int resolvedMemoryGb = memoryGb;
        boolean officialMatch;
        boolean compatible;
        String hint;

        if (exact.isPresent()) {
            OfficialFlavor f = exact.get();
            resolvedFlavor = f.flavorId();
            officialMatch = true;
            compatible = true;
            hint = "已匹配华为云官方标准规格 " + f.flavorId() + " (" + f.vcpu() + "C" + f.memoryGb() + "G)";
        } else if (Boolean.TRUE.equals(request.getAutoMatchOfficialFlavor())) {
            OfficialFlavor matched = HuaweiFlavorCatalog.matchNearestOfficial(vcpu, memoryGb)
                    .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST,
                            "未找到可匹配 " + vcpu + "C" + memoryGb + "G 的华为云官方规格"));
            resolvedFlavor = matched.flavorId();
            resolvedVcpu = matched.vcpu();
            resolvedMemoryGb = matched.memoryGb();
            officialMatch = true;
            compatible = true;
            hint = "已自动对齐最近华为云官方规格 " + matched.flavorId() + " (" + matched.vcpu() + "C" + matched.memoryGb() + "G)";
        } else {
            resolvedFlavor = "custom-" + vcpu + "c" + memoryGb + "g";
            officialMatch = false;
            compatible = !huaweicloudMode;
            hint = huaweicloudMode
                    ? "华为云真云模式不支持此非常规规格，请开启自动匹配官方规格"
                    : "Mock 模式支持自定义规格；切换至华为云真云模式需开启自动对齐官方规格";
        }

        PriceQuoteResult computeQuote = cloudPricingService.quoteEcsComputeHourly(resolvedFlavor, resolvedVcpu, resolvedMemoryGb);
        PriceQuoteResult diskQuote = cloudPricingService.quoteDiskHourly(diskType, diskGb);

        double computeHourly = HuaweiFlavorCatalog.round4(computeQuote.hourlyPrice().doubleValue());
        double diskHourly = HuaweiFlavorCatalog.round4(diskQuote.hourlyPrice().doubleValue());
        double hourlyCost = HuaweiFlavorCatalog.round4(computeHourly + diskHourly);
        double dailyCost = HuaweiFlavorCatalog.round2(hourlyCost * 24.0);
        double monthlyCost = HuaweiFlavorCatalog.round2(hourlyCost * 24.0 * 30.0);

        PricingSummary pricingSummary = summarizeQuotes(List.of(computeQuote, diskQuote), huaweicloudMode, false);

        return CostEstimateVO.builder()
                .resolvedFlavor(resolvedFlavor)
                .resolvedVcpu(resolvedVcpu)
                .resolvedMemoryGb(resolvedMemoryGb)
                .officialMatch(officialMatch)
                .cloudMode(cloudMode)
                .compatibleWithCurrentMode(compatible)
                .compatibilityHint(hint)
                .computeHourly(computeHourly)
                .diskHourly(diskHourly)
                .hourlyCost(hourlyCost)
                .dailyCost(dailyCost)
                .monthlyCost(monthlyCost)
                .pricingSource(pricingSummary.pricingSource())
                .pricingSourceLabel(pricingSummary.pricingSourceLabel())
                .pricingNote(pricingSummary.pricingNote())
                .fallbackReason(pricingSummary.fallbackReason())
                .build();
    }

    public CostOverviewVO getCostOverview() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        boolean huaweicloudMode = "huaweicloud".equalsIgnoreCase(resolveCloudMode());

        LambdaQueryWrapper<CloudEcsInstance> ecsWrapper = new LambdaQueryWrapper<CloudEcsInstance>()
                .ne(CloudEcsInstance::getStatus, "DELETED");
        LambdaQueryWrapper<CloudEvsVolume> evsWrapper = new LambdaQueryWrapper<CloudEvsVolume>()
                .ne(CloudEvsVolume::getStatus, "DELETED");
        LambdaQueryWrapper<CloudEip> eipWrapper = new LambdaQueryWrapper<CloudEip>()
                .notIn(CloudEip::getStatus, "RELEASED", "DELETED");

        if (!isAdmin) {
            ecsWrapper.eq(CloudEcsInstance::getUserId, currentUser.getUserId());
            evsWrapper.eq(CloudEvsVolume::getUserId, currentUser.getUserId());
            eipWrapper.eq(CloudEip::getUserId, currentUser.getUserId());
        }

        List<CloudEcsInstance> ecsList = safeList(cloudEcsInstanceMapper.selectList(ecsWrapper));
        List<CloudEvsVolume> evsList = safeList(cloudEvsVolumeMapper.selectList(evsWrapper));
        List<CloudEip> eipList = safeList(cloudEipMapper.selectList(eipWrapper));

        int runningCount = 0;
        int stoppedCount = 0;
        int autoShutdownProtected = 0;
        int leaseProtected = 0;
        double computeHourly = 0.0;
        double storageHourly = 0.0;
        int totalSavedIdleHours = 0;
        double totalSavedCost = 0.0;

        List<CostOverviewVO.InstanceCostItem> costItems = new ArrayList<>();
        List<PriceQuoteResult> collectedQuotes = new ArrayList<>();

        for (CloudEcsInstance ecs : ecsList) {
            int vcpu = ecs.getVcpu() != null ? ecs.getVcpu() : 1;
            int memGb = ecs.getMemoryGb() != null ? ecs.getMemoryGb() : 1;
            int sysDiskGb = ecs.getSystemDiskGb() != null ? ecs.getSystemDiskGb() : HuaweiFlavorCatalog.MIN_SYSTEM_DISK_GB;
            String sysDiskType = StringUtils.hasText(ecs.getSystemDiskType()) ? ecs.getSystemDiskType() : "GPSSD";

            PriceQuoteResult computeQuote = cloudPricingService.quoteEcsComputeHourly(ecs.getFlavorId(), vcpu, memGb);
            PriceQuoteResult diskQuote = cloudPricingService.quoteDiskHourly(sysDiskType, sysDiskGb);
            collectedQuotes.add(computeQuote);
            collectedQuotes.add(diskQuote);

            double ecsCompute = computeQuote.hourlyPrice().doubleValue();
            double ecsDisk = diskQuote.hourlyPrice().doubleValue();
            boolean running = "RUNNING".equalsIgnoreCase(ecs.getStatus());

            if (running) {
                runningCount++;
                computeHourly += ecsCompute;
            } else if ("STOPPED".equalsIgnoreCase(ecs.getStatus())) {
                stoppedCount++;
            }
            storageHourly += ecsDisk;

            boolean autoShutdownOn = Integer.valueOf(1).equals(ecs.getAutoShutdownEnabled());
            if (autoShutdownOn) {
                autoShutdownProtected++;
            }
            if (ecs.getLeaseExpireAt() != null) {
                leaseProtected++;
            }

            int savedHours = ecs.getSavedIdleHours() != null ? ecs.getSavedIdleHours() : 0;
            totalSavedIdleHours += savedHours;
            totalSavedCost += ecsCompute * savedHours;

            if (running || "STOPPED".equalsIgnoreCase(ecs.getStatus())) {
                double instanceHourly = HuaweiFlavorCatalog.round4((running ? ecsCompute : 0.0) + ecsDisk);
                costItems.add(CostOverviewVO.InstanceCostItem.builder()
                        .ecsId(ecs.getId())
                        .name(ecs.getInstanceName())
                        .flavor(ecs.getFlavorId())
                        .status(ecs.getStatus())
                        .hourlyCost(instanceHourly)
                        .dailyCost(HuaweiFlavorCatalog.round2(instanceHourly * 24.0))
                        .autoShutdownEnabled(autoShutdownOn)
                        .savedIdleHours(savedHours)
                        .build());
            }
        }

        for (CloudEvsVolume vol : evsList) {
            int sizeGb = vol.getSizeGb() != null ? vol.getSizeGb() : 0;
            if (sizeGb > 0) {
                PriceQuoteResult evsQuote = cloudPricingService.quoteDiskHourly(vol.getVolumeType(), sizeGb);
                collectedQuotes.add(evsQuote);
                storageHourly += evsQuote.hourlyPrice().doubleValue();
            }
        }

        double networkHourly = 0.0;
        for (CloudEip eip : eipList) {
            int bw = eip.getBandwidthMbps() != null ? eip.getBandwidthMbps() : 1;
            PriceQuoteResult eipQuote = cloudPricingService.quoteEipHourly(bw);
            collectedQuotes.add(eipQuote);
            networkHourly += eipQuote.hourlyPrice().doubleValue();
        }

        double roundedCompute = HuaweiFlavorCatalog.round4(computeHourly);
        double roundedStorage = HuaweiFlavorCatalog.round4(storageHourly);
        double roundedNetwork = HuaweiFlavorCatalog.round4(networkHourly);
        double totalHourly = HuaweiFlavorCatalog.round4(roundedCompute + roundedStorage + roundedNetwork);

        List<CostOverviewVO.InstanceCostItem> topInstances = costItems.stream()
                .sorted(Comparator.comparingDouble(CostOverviewVO.InstanceCostItem::getHourlyCost).reversed()
                        .thenComparing(CostOverviewVO.InstanceCostItem::getEcsId))
                .limit(5)
                .toList();

        PricingSummary pricingSummary = summarizeQuotes(collectedQuotes, huaweicloudMode, true);

        return CostOverviewVO.builder()
                .runningEcsCount(runningCount)
                .stoppedEcsCount(stoppedCount)
                .autoShutdownProtectedCount(autoShutdownProtected)
                .leaseProtectedCount(leaseProtected)
                .computeHourlyCost(roundedCompute)
                .storageHourlyCost(roundedStorage)
                .networkHourlyCost(roundedNetwork)
                .currentHourlyCost(totalHourly)
                .estimatedDailyCost(HuaweiFlavorCatalog.round2(totalHourly * 24.0))
                .estimatedMonthlyCost(HuaweiFlavorCatalog.round2(totalHourly * 24.0 * 30.0))
                .totalSavedIdleHours(totalSavedIdleHours)
                .totalSavedCost(HuaweiFlavorCatalog.round2(totalSavedCost))
                .pricingSource(pricingSummary.pricingSource())
                .pricingSourceLabel(pricingSummary.pricingSourceLabel())
                .pricingNote(pricingSummary.pricingNote())
                .fallbackReason(pricingSummary.fallbackReason())
                .topCostInstances(topInstances)
                .build();
    }

    private PricingSummary summarizeQuotes(List<PriceQuoteResult> quotes,
                                           boolean huaweicloudMode,
                                           boolean overviewScope) {
        if (quotes == null || quotes.isEmpty()) {
            return new PricingSummary(
                    CloudPricingClient.SOURCE_LOCAL_REFERENCE,
                    CloudPricingClient.LABEL_LOCAL_REFERENCE,
                    (overviewScope && huaweicloudMode) ? EMPTY_OVERVIEW_HW_NOTE : MOCK_REF_NOTE,
                    null
            );
        }

        boolean allLiveBss = quotes.stream().allMatch(PriceQuoteResult::isLiveBss);
        if (allLiveBss) {
            return new PricingSummary(
                    CloudPricingClient.SOURCE_HUAWEICLOUD_BSS,
                    CloudPricingClient.LABEL_HUAWEICLOUD_BSS,
                    LIVE_BSS_NOTE,
                    null
            );
        }

        String firstFallbackReason = quotes.stream()
                .map(PriceQuoteResult::fallbackReason)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);

        String note = huaweicloudMode ? FALLBACK_REF_NOTE : MOCK_REF_NOTE;
        if (quotes.stream().anyMatch(q -> !q.isLiveBss() && StringUtils.hasText(q.pricingNote()))) {
            note = quotes.stream()
                    .filter(q -> !q.isLiveBss())
                    .map(PriceQuoteResult::pricingNote)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(note);
        }

        return new PricingSummary(
                CloudPricingClient.SOURCE_LOCAL_REFERENCE,
                CloudPricingClient.LABEL_LOCAL_REFERENCE,
                note,
                firstFallbackReason
        );
    }

    private String resolveCloudMode() {
        return cloudProperties != null && StringUtils.hasText(cloudProperties.getMode())
                ? cloudProperties.getMode()
                : "mock";
    }

    private <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    private record PricingSummary(
            String pricingSource,
            String pricingSourceLabel,
            String pricingNote,
            String fallbackReason
    ) {
    }
}
