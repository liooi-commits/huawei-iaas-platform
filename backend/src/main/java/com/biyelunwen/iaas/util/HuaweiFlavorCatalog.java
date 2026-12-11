package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class HuaweiFlavorCatalog {

    private HuaweiFlavorCatalog() {
    }

    public record OfficialFlavor(
            String flavorId,
            String name,
            int vcpu,
            int memoryGb,
            double hourlyPrice,
            String description
    ) {
    }

    public record ResolvedFlavor(
            String flavorId,
            int vcpu,
            int memoryGb,
            int systemDiskGb,
            String systemDiskType,
            boolean officialMatch,
            boolean upgradedToOfficial,
            double estimatedHourlyPrice
    ) {
    }

    public static final List<Integer> VCPU_OPTIONS = List.of(1, 2, 4, 8);
    public static final List<Integer> MEMORY_OPTIONS = List.of(1, 2, 4, 8, 16);
    public static final List<String> DISK_TYPES = List.of("GPSSD", "SSD", "SAS");
    public static final Set<String> DISK_TYPE_SET = Set.of("GPSSD", "SSD", "SAS");
    public static final int MIN_SYSTEM_DISK_GB = 40;
    public static final int MAX_SYSTEM_DISK_GB = 200;
    public static final int USER_MAX_LEASE_HOURS = 168;
    public static final int ADMIN_MAX_LEASE_HOURS = 720;
    public static final String DEFAULT_LEASE_ACTION = "STOP";
    public static final List<Integer> LEASE_PRESETS = List.of(2, 6, 12, 24, 72, 168);

    public static final List<OfficialFlavor> OFFICIAL_FLAVORS = List.of(
            new OfficialFlavor("s6.small.1", "通用入门型 s6.small.1", 1, 1, 0.08, "1 vCPU / 1 GB · 轻量实训测试"),
            new OfficialFlavor("s6.medium.2", "通用入门型 s6.medium.2", 1, 2, 0.14, "1 vCPU / 2 GB · 基础 Web 服务"),
            new OfficialFlavor("s6.large.1", "通用入门型 s6.large.1", 2, 2, 0.22, "2 vCPU / 2 GB · 轻量并发服务"),
            new OfficialFlavor("s6.large.2", "通用入门型 s6.large.2", 2, 4, 0.28, "2 vCPU / 4 GB · 标准应用节点"),
            new OfficialFlavor("s6.large.4", "通用入门型 s6.large.4", 2, 8, 0.44, "2 vCPU / 8 GB · 内存友好型服务"),
            new OfficialFlavor("c6.xlarge.1", "计算增强型 c6.xlarge.1", 4, 4, 0.46, "4 vCPU / 4 GB · 计算密集型实训"),
            new OfficialFlavor("c6.xlarge.2", "计算增强型 c6.xlarge.2", 4, 8, 0.58, "4 vCPU / 8 GB · 编译与高并发实训"),
            new OfficialFlavor("c6.xlarge.4", "计算增强型 c6.xlarge.4", 4, 16, 0.86, "4 vCPU / 16 GB · 数据处理节点"),
            new OfficialFlavor("c6.2xlarge.2", "计算增强型 c6.2xlarge.2", 8, 16, 1.16, "8 vCPU / 16 GB · 高性能容器节点")
    );

    public static Optional<OfficialFlavor> findByFlavorId(String flavorId) {
        if (!StringUtils.hasText(flavorId)) {
            return Optional.empty();
        }
        String target = flavorId.trim();
        return OFFICIAL_FLAVORS.stream()
                .filter(f -> f.flavorId().equalsIgnoreCase(target))
                .findFirst();
    }

    public static Optional<OfficialFlavor> findExactOfficial(int vcpu, int memoryGb) {
        return OFFICIAL_FLAVORS.stream()
                .filter(f -> f.vcpu() == vcpu && f.memoryGb() == memoryGb)
                .findFirst();
    }

    public static Optional<OfficialFlavor> matchNearestOfficial(int vcpu, int memoryGb) {
        return OFFICIAL_FLAVORS.stream()
                .filter(f -> f.vcpu() >= vcpu && f.memoryGb() >= memoryGb)
                .min(Comparator.comparingInt(OfficialFlavor::vcpu)
                        .thenComparingInt(OfficialFlavor::memoryGb));
    }

    public static double computeHourlyCost(int vcpu, int memoryGb) {
        double raw = findExactOfficial(vcpu, memoryGb)
                .map(OfficialFlavor::hourlyPrice)
                .orElseGet(() -> vcpu * 0.08 + memoryGb * 0.03);
        return round4(raw);
    }

    public static double diskHourlyRatePerGb(String diskType) {
        if ("SSD".equalsIgnoreCase(diskType)) {
            return 0.0015;
        }
        if ("SAS".equalsIgnoreCase(diskType)) {
            return 0.0005;
        }
        return 0.0010;
    }

    public static double diskHourlyCost(int sizeGb, String diskType) {
        return round4(Math.max(0, sizeGb) * diskHourlyRatePerGb(diskType));
    }

    public static double eipHourlyCost(int bandwidthMbps) {
        return round4(0.02 + 0.015 * Math.max(1, bandwidthMbps));
    }

    public static double estimateHourlyPrice(int vcpu, int memoryGb, int systemDiskGb, String diskType) {
        double computePrice = computeHourlyCost(vcpu, memoryGb);
        double diskUnitMultiplier = "SSD".equalsIgnoreCase(diskType) ? 0.035 : ("SAS".equalsIgnoreCase(diskType) ? 0.025 : 0.02);
        double diskDeltaPrice = Math.max(0, systemDiskGb - MIN_SYSTEM_DISK_GB) / 40.0 * diskUnitMultiplier;
        return round2(computePrice + diskDeltaPrice);
    }

    public static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public static double round4(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }

    public static ResolvedFlavor resolveForCreate(String requestedFlavorId,
                                                  Integer requestedVcpu,
                                                  Integer requestedMemoryGb,
                                                  Integer requestedDiskGb,
                                                  String requestedDiskType,
                                                  boolean autoMatchOfficialFlavor,
                                                  String cloudMode) {
        int diskGb = requestedDiskGb != null ? requestedDiskGb : MIN_SYSTEM_DISK_GB;
        if (diskGb < MIN_SYSTEM_DISK_GB || diskGb > MAX_SYSTEM_DISK_GB) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "系统盘容量必须在 " + MIN_SYSTEM_DISK_GB + "~" + MAX_SYSTEM_DISK_GB + " GB 之间");
        }
        String diskType = StringUtils.hasText(requestedDiskType)
                ? requestedDiskType.trim().toUpperCase()
                : "GPSSD";
        if (!DISK_TYPE_SET.contains(diskType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的系统盘类型: " + diskType + "，仅支持 " + DISK_TYPES);
        }

        boolean huaweicloudMode = "huaweicloud".equalsIgnoreCase(cloudMode);

        if (StringUtils.hasText(requestedFlavorId)) {
            String trimmedId = requestedFlavorId.trim();
            Optional<OfficialFlavor> officialById = findByFlavorId(trimmedId);
            if (requestedVcpu == null || requestedMemoryGb == null) {
                OfficialFlavor f = officialById.orElseThrow(() ->
                        new BusinessException(ErrorCode.BAD_REQUEST, "未知规格 ID 且未提供 vCPU/内存参数: " + trimmedId));
                double price = estimateHourlyPrice(f.vcpu(), f.memoryGb(), diskGb, diskType);
                return new ResolvedFlavor(f.flavorId(), f.vcpu(), f.memoryGb(), diskGb, diskType, true, false, price);
            }
            Optional<OfficialFlavor> exact = findExactOfficial(requestedVcpu, requestedMemoryGb);
            boolean official = officialById.isPresent() || exact.isPresent();
            double price = estimateHourlyPrice(requestedVcpu, requestedMemoryGb, diskGb, diskType);
            return new ResolvedFlavor(trimmedId, requestedVcpu, requestedMemoryGb, diskGb, diskType, official, false, price);
        }

        if (requestedVcpu == null || requestedMemoryGb == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请指定预设规格 flavorId，或同时提供自定义 vcpu 与 memoryGb");
        }
        if (!VCPU_OPTIONS.contains(requestedVcpu)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的 vCPU 核数: " + requestedVcpu + "，可选值 " + VCPU_OPTIONS);
        }
        if (!MEMORY_OPTIONS.contains(requestedMemoryGb)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的内存容量: " + requestedMemoryGb + " GB，可选值 " + MEMORY_OPTIONS);
        }

        Optional<OfficialFlavor> exact = findExactOfficial(requestedVcpu, requestedMemoryGb);
        if (exact.isPresent()) {
            OfficialFlavor f = exact.get();
            double price = estimateHourlyPrice(f.vcpu(), f.memoryGb(), diskGb, diskType);
            return new ResolvedFlavor(f.flavorId(), f.vcpu(), f.memoryGb(), diskGb, diskType, true, false, price);
        }

        if (autoMatchOfficialFlavor) {
            OfficialFlavor matched = matchNearestOfficial(requestedVcpu, requestedMemoryGb)
                    .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST,
                            "未找到可匹配 " + requestedVcpu + "C" + requestedMemoryGb + "G 的华为云官方规格"));
            double price = estimateHourlyPrice(matched.vcpu(), matched.memoryGb(), diskGb, diskType);
            return new ResolvedFlavor(matched.flavorId(), matched.vcpu(), matched.memoryGb(), diskGb, diskType, true, true, price);
        }

        if (huaweicloudMode) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "华为云真云模式不支持非常规规格组合 " + requestedVcpu + "C" + requestedMemoryGb
                            + "G，请选择标准规格或开启自动匹配官方规格");
        }

        String customFlavorId = "custom-" + requestedVcpu + "c" + requestedMemoryGb + "g";
        double price = estimateHourlyPrice(requestedVcpu, requestedMemoryGb, diskGb, diskType);
        return new ResolvedFlavor(customFlavorId, requestedVcpu, requestedMemoryGb, diskGb, diskType, false, false, price);
    }
}
