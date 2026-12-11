package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCatalogClient;
import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.cloud.CloudIamClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver.ProjectResolution;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.CloudConnectivityVO.ServiceProbeVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@Service
public class CloudConnectivityService {

    private final CloudProperties cloudProperties;
    private final CloudEcsClient cloudEcsClient;
    private final CloudEvsClient cloudEvsClient;
    private final CloudObsClient cloudObsClient;
    private final CloudNetworkClient cloudNetworkClient;
    private final CloudCesClient cloudCesClient;
    private final CloudCatalogClient cloudCatalogClient;
    private final CloudIamClient cloudIamClient;
    private final CloudProjectResolver cloudProjectResolver;

    @Autowired
    public CloudConnectivityService(CloudProperties cloudProperties,
                                    CloudEcsClient cloudEcsClient,
                                    CloudEvsClient cloudEvsClient,
                                    CloudObsClient cloudObsClient,
                                    CloudNetworkClient cloudNetworkClient,
                                    CloudCesClient cloudCesClient,
                                    @Nullable CloudCatalogClient cloudCatalogClient,
                                    @Nullable CloudIamClient cloudIamClient,
                                    @Nullable CloudProjectResolver cloudProjectResolver) {
        this.cloudProperties = cloudProperties;
        this.cloudEcsClient = cloudEcsClient;
        this.cloudEvsClient = cloudEvsClient;
        this.cloudObsClient = cloudObsClient;
        this.cloudNetworkClient = cloudNetworkClient;
        this.cloudCesClient = cloudCesClient;
        this.cloudCatalogClient = cloudCatalogClient;
        this.cloudIamClient = cloudIamClient;
        this.cloudProjectResolver = cloudProjectResolver;
    }

    public CloudConnectivityService(CloudProperties cloudProperties,
                                    CloudEcsClient cloudEcsClient,
                                    CloudEvsClient cloudEvsClient,
                                    CloudObsClient cloudObsClient,
                                    CloudNetworkClient cloudNetworkClient,
                                    CloudCesClient cloudCesClient) {
        this(cloudProperties, cloudEcsClient, cloudEvsClient, cloudObsClient,
                cloudNetworkClient, cloudCesClient, null, null, null);
    }

    public CloudConnectivityService(CloudProperties cloudProperties,
                                    CloudEcsClient cloudEcsClient,
                                    CloudEvsClient cloudEvsClient,
                                    CloudObsClient cloudObsClient,
                                    CloudNetworkClient cloudNetworkClient,
                                    CloudCesClient cloudCesClient,
                                    CloudCatalogClient cloudCatalogClient) {
        this(cloudProperties, cloudEcsClient, cloudEvsClient, cloudObsClient,
                cloudNetworkClient, cloudCesClient, cloudCatalogClient, null, null);
    }

    public CloudConnectivityVO checkConnectivity() {
        long suiteStartNs = System.nanoTime();
        String mode = cloudProperties.getMode();
        CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
        String region = hc != null && StringUtils.hasText(hc.getRegion()) ? hc.getRegion().trim() : "cn-north-4";

        boolean akOk = hc != null && CloudProjectResolver.isRealValue(hc.getAk());
        boolean skOk = hc != null && CloudProjectResolver.isRealValue(hc.getSk());
        boolean explicitProjectOk = hc != null && CloudProjectResolver.isRealValue(hc.getProjectId());

        if (!"mock".equalsIgnoreCase(mode) && (!akOk || !skOk)) {
            return buildMissingCredentialsResult(mode, region, akOk, skOk, explicitProjectOk, suiteStartNs);
        }
        if (!"mock".equalsIgnoreCase(mode) && cloudIamClient == null && !explicitProjectOk) {
            return buildMissingCredentialsResult(mode, region, akOk, skOk, false, suiteStartNs);
        }

        List<ServiceProbeVO> probes = new ArrayList<>(7);
        ProjectResolution resolution = null;

        if (cloudIamClient != null) {
            ServiceProbeVO iamProbe = probeService("IAM", cloudIamClient::probeConnectivity);
            probes.add(iamProbe);
            if (cloudProjectResolver != null) {
                if ("mock".equalsIgnoreCase(mode) || "UP".equals(iamProbe.getStatus()) || explicitProjectOk) {
                    resolution = cloudProjectResolver.resolveForRegion(region);
                }
            }
        } else if (cloudProjectResolver != null && ("mock".equalsIgnoreCase(mode) || explicitProjectOk)) {
            resolution = cloudProjectResolver.resolveForRegion(region);
        }

        String matchedProjectId = resolution != null && StringUtils.hasText(resolution.projectId())
                ? resolution.projectId()
                : (explicitProjectOk ? hc.getProjectId().trim() : null);
        String projectIdSource = resolution != null
                ? resolution.source()
                : (explicitProjectOk ? CloudProjectResolver.SOURCE_CONFIGURED : CloudProjectResolver.SOURCE_MISSING);
        int discoveredCount = resolution != null ? resolution.discoveredProjectCount() : 0;
        List<String> availableRegions = resolution != null && resolution.availableRegions() != null
                ? resolution.availableRegions()
                : List.of();
        boolean effectiveProjectOk = explicitProjectOk || StringUtils.hasText(matchedProjectId);

        if (!"mock".equalsIgnoreCase(mode) && !effectiveProjectOk) {
            probes.add(missingProjectProbe("ECS"));
            probes.add(missingProjectProbe("IMS"));
            probes.add(missingProjectProbe("EVS"));
            probes.add(probeService("OBS", cloudObsClient::probeConnectivity));
            probes.add(missingProjectProbe("VPC_EIP"));
            probes.add(missingProjectProbe("CES"));
        } else {
            probes.add(probeService("ECS", cloudEcsClient::probeConnectivity));
            if (cloudCatalogClient != null) {
                probes.add(probeService("IMS", cloudCatalogClient::probeConnectivity));
            }
            probes.add(probeService("EVS", cloudEvsClient::probeConnectivity));
            probes.add(probeService("OBS", cloudObsClient::probeConnectivity));
            probes.add(probeService("VPC_EIP", cloudNetworkClient::probeConnectivity));
            probes.add(probeService("CES", cloudCesClient::probeConnectivity));
        }

        long upCount = probes.stream().filter(p -> "UP".equals(p.getStatus())).count();
        String overallStatus;
        if (upCount == probes.size()) {
            overallStatus = "UP";
        } else if (upCount == 0) {
            overallStatus = "DOWN";
        } else {
            overallStatus = "DEGRADED";
        }

        long totalMs = Math.max(1L, (System.nanoTime() - suiteStartNs) / 1_000_000L);
        return CloudConnectivityVO.builder()
                .cloudMode(mode)
                .region(region)
                .projectIdConfigured(effectiveProjectOk)
                .akConfigured(akOk)
                .skConfigured(skOk)
                .overallStatus(overallStatus)
                .diagnosticSummary(buildSummary(mode, upCount, probes))
                .checkedAt(LocalDateTime.now())
                .totalLatencyMs(totalMs)
                .discoveredProjectCount(discoveredCount)
                .matchedProjectId(matchedProjectId)
                .availableRegions(availableRegions)
                .projectIdSource(projectIdSource)
                .services(probes)
                .build();
    }

    private CloudConnectivityVO buildMissingCredentialsResult(String mode,
                                                              String region,
                                                              boolean akOk,
                                                              boolean skOk,
                                                              boolean projectOk,
                                                              long suiteStartNs) {
        List<String> names;
        if (cloudIamClient != null) {
            names = cloudCatalogClient != null
                    ? List.of("IAM", "ECS", "IMS", "EVS", "OBS", "VPC_EIP", "CES")
                    : List.of("IAM", "ECS", "EVS", "OBS", "VPC_EIP", "CES");
        } else {
            names = cloudCatalogClient != null
                    ? List.of("ECS", "IMS", "EVS", "OBS", "VPC_EIP", "CES")
                    : List.of("ECS", "EVS", "OBS", "VPC_EIP", "CES");
        }
        List<ServiceProbeVO> probes = new ArrayList<>(names.size());
        for (String name : names) {
            probes.add(ServiceProbeVO.builder()
                    .serviceName(name)
                    .status("DOWN")
                    .latencyMs(0L)
                    .message("华为云 AK/SK" + (cloudIamClient == null ? " 或 Project ID" : "") + " 未配置或仍为占位符")
                    .diagnosticCategory(HuaweiCloudErrorTranslator.CAT_MISSING_CREDENTIALS)
                    .remediationHint("请在 .env 中填入真实 HUAWEICLOUD_AK、HUAWEICLOUD_SK（Project ID 可留空由 IAM 自动发现）后重启后端")
                    .build());
        }
        return CloudConnectivityVO.builder()
                .cloudMode(mode)
                .region(region)
                .projectIdConfigured(projectOk)
                .akConfigured(akOk)
                .skConfigured(skOk)
                .overallStatus("DOWN")
                .diagnosticSummary("未检测到有效的华为云访问凭证（AK/SK），无法发起真实云端连通性探测")
                .checkedAt(LocalDateTime.now())
                .totalLatencyMs(Math.max(1L, (System.nanoTime() - suiteStartNs) / 1_000_000L))
                .discoveredProjectCount(0)
                .matchedProjectId(null)
                .availableRegions(List.of())
                .projectIdSource(CloudProjectResolver.SOURCE_MISSING)
                .services(probes)
                .build();
    }

    private ServiceProbeVO missingProjectProbe(String serviceName) {
        return ServiceProbeVO.builder()
                .serviceName(serviceName)
                .status("DOWN")
                .latencyMs(0L)
                .message("未能解析目标地域的 Project ID，请检查 HUAWEICLOUD_PROJECT_ID 或 IAM 项目发现结果")
                .diagnosticCategory(HuaweiCloudErrorTranslator.CAT_PROJECT_REGION_MISMATCH)
                .remediationHint("请在 .env 指定 HUAWEICLOUD_PROJECT_ID 或确保子账号在目标地域存在启用的 IAM 项目")
                .build();
    }

    private String buildSummary(String mode, long upCount, List<ServiceProbeVO> probes) {
        if ("mock".equalsIgnoreCase(mode)) {
            return "当前处于 Mock 演示模式，全部 " + probes.size() + " 项云服务仿真探针均已就绪";
        }
        if (upCount == probes.size()) {
            return "全部 " + probes.size() + " 项华为云核心服务只读探针连通正常";
        }
        if (upCount == 0) {
            return "全部 " + probes.size() + " 项华为云服务探测失败，请根据各服务诊断分类与修复建议排查";
        }
        return upCount + "/" + probes.size() + " 项华为云服务连通正常，其余服务存在权限、区域匹配或配置异常";
    }

    private ServiceProbeVO probeService(String name, Supplier<String> probeFn) {
        long startNs = System.nanoTime();
        try {
            String message = probeFn.get();
            long ms = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            return ServiceProbeVO.builder()
                    .serviceName(name)
                    .status("UP")
                    .latencyMs(ms)
                    .message(message)
                    .diagnosticCategory(HuaweiCloudErrorTranslator.CAT_OK)
                    .build();
        } catch (Exception ex) {
            long ms = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            HuaweiCloudErrorTranslator.DiagnosticResult diag = HuaweiCloudErrorTranslator.classifyError(ex);
            return ServiceProbeVO.builder()
                    .serviceName(name)
                    .status("DOWN")
                    .latencyMs(ms)
                    .message(diag.translatedMessage())
                    .diagnosticCategory(diag.diagnosticCategory())
                    .remediationHint(diag.remediationHint())
                    .build();
        }
    }
}
