package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudIamClient;
import com.biyelunwen.iaas.cloud.CloudIamClient.CloudProjectInfo;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.vo.CloudRegionStatusVO;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class CloudProjectResolver {

    public static final String IAM_PROJECTS_KEY_PREFIX = "iaas:cloud:iam:projects:";
    public static final String SOURCE_CONFIGURED = "CONFIGURED";
    public static final String SOURCE_IAM_AUTO_DISCOVERED = "IAM_AUTO_DISCOVERED";
    public static final String SOURCE_MISSING = "MISSING";

    private static final Map<String, String> REGION_DISPLAY_NAMES = createRegionCatalog();

    private final CloudProperties cloudProperties;
    private final IaasProperties iaasProperties;
    @Autowired(required = false)
    private final CloudIamClient cloudIamClient;
    @Autowired(required = false)
    private final StringRedisTemplate stringRedisTemplate;
    @Autowired(required = false)
    private final ObjectMapper objectMapper;

    public CloudProjectResolver(CloudProperties cloudProperties, CloudIamClient cloudIamClient) {
        this(cloudProperties, new IaasProperties(), cloudIamClient, null, null);
    }

    public record ProjectResolution(
            String projectId,
            String region,
            String source,
            int discoveredProjectCount,
            List<String> availableRegions
    ) {
    }

    public String resolveProjectId() {
        return resolveForRegion(null).projectId();
    }

    public String resolveProjectId(String targetRegion) {
        return resolveForRegion(targetRegion).projectId();
    }

    public String requireProjectId() {
        return requireProjectId(null);
    }

    public String requireProjectId(String targetRegion) {
        ProjectResolution res = resolveForRegion(targetRegion);
        if (!StringUtils.hasText(res.projectId())) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                    "华为云 Project ID 未配置且未能通过 IAM 自动发现匹配地域 [" + res.region() + "] 的启用项目");
        }
        return res.projectId();
    }

    public ProjectResolution resolveForRegion(String targetRegion) {
        CloudProperties.HuaweiCloud hc = cloudProperties != null && cloudProperties.getHuaweicloud() != null
                ? cloudProperties.getHuaweicloud()
                : new CloudProperties.HuaweiCloud();
        String configuredRegion = StringUtils.hasText(hc.getRegion()) ? hc.getRegion().trim() : "cn-north-4";
        String resolvedRegion = StringUtils.hasText(targetRegion) ? targetRegion.trim() : configuredRegion;

        boolean explicitProjectConfigured = isRealValue(hc.getProjectId());
        boolean queryingDefaultRegion = resolvedRegion.equalsIgnoreCase(configuredRegion);

        List<CloudProjectInfo> projects = List.of();
        if (hasUsableAkSk(hc) || isMockMode()) {
            try {
                projects = listCachedProjects();
            } catch (Exception ex) {
                log.warn("IAM project auto-discovery skipped for region {}: {}", resolvedRegion, ex.getMessage());
            }
        }

        List<String> availableRegions = extractAvailableRegions(projects);

        if (explicitProjectConfigured && queryingDefaultRegion) {
            return new ProjectResolution(
                    hc.getProjectId().trim(),
                    resolvedRegion,
                    SOURCE_CONFIGURED,
                    projects.size(),
                    availableRegions
            );
        }

        Optional<CloudProjectInfo> matched = matchProjectByRegion(projects, resolvedRegion);
        if (matched.isPresent()) {
            return new ProjectResolution(
                    matched.get().projectId(),
                    resolvedRegion,
                    SOURCE_IAM_AUTO_DISCOVERED,
                    projects.size(),
                    availableRegions
            );
        }

        if (explicitProjectConfigured) {
            return new ProjectResolution(
                    hc.getProjectId().trim(),
                    resolvedRegion,
                    SOURCE_CONFIGURED,
                    projects.size(),
                    availableRegions
            );
        }

        return new ProjectResolution(
                null,
                resolvedRegion,
                SOURCE_MISSING,
                projects.size(),
                availableRegions
        );
    }

    public List<CloudProjectInfo> listCachedProjects() {
        if (cloudIamClient == null) {
            return List.of();
        }
        CloudProperties.HuaweiCloud hc = cloudProperties != null ? cloudProperties.getHuaweicloud() : null;
        if (!isMockMode() && !hasUsableAkSk(hc)) {
            return List.of();
        }

        String cacheKey = buildCacheKey();
        if (stringRedisTemplate != null && objectMapper != null) {
            try {
                String cached = stringRedisTemplate.opsForValue().get(cacheKey);
                if (StringUtils.hasText(cached)) {
                    List<CloudProjectInfo> parsed = objectMapper.readValue(
                            cached, new TypeReference<List<CloudProjectInfo>>() {});
                    if (parsed != null) {
                        return parsed;
                    }
                }
            } catch (Exception ex) {
                log.warn("Failed to read IAM projects cache {}: {}", cacheKey, ex.getMessage());
            }
        }

        List<CloudProjectInfo> fresh = cloudIamClient.listProjects();
        if (fresh == null) {
            fresh = List.of();
        }

        if (!fresh.isEmpty() && stringRedisTemplate != null && objectMapper != null) {
            try {
                long ttl = iaasProperties != null && iaasProperties.getCache() != null
                        ? iaasProperties.getCache().getCloudIamProjectsTtlSeconds()
                        : 600L;
                if (ttl > 0) {
                    stringRedisTemplate.opsForValue().set(
                            cacheKey,
                            objectMapper.writeValueAsString(fresh),
                            ttl,
                            TimeUnit.SECONDS
                    );
                }
            } catch (Exception ex) {
                log.warn("Failed to write IAM projects cache {}: {}", cacheKey, ex.getMessage());
            }
        }
        return fresh;
    }

    public void evictProjectsCache() {
        if (stringRedisTemplate == null) {
            return;
        }
        try {
            stringRedisTemplate.delete(buildCacheKey());
        } catch (Exception ex) {
            log.warn("Failed to evict IAM projects cache: {}", ex.getMessage());
        }
    }

    public List<CloudRegionStatusVO> listAvailableRegions() {
        CloudProperties.HuaweiCloud hc = cloudProperties != null && cloudProperties.getHuaweicloud() != null
                ? cloudProperties.getHuaweicloud()
                : new CloudProperties.HuaweiCloud();
        String activeRegion = StringUtils.hasText(hc.getRegion()) ? hc.getRegion().trim() : "cn-north-4";
        boolean explicitProjectConfigured = isRealValue(hc.getProjectId());

        List<CloudProjectInfo> projects = List.of();
        if (hasUsableAkSk(hc) || isMockMode()) {
            try {
                projects = listCachedProjects();
            } catch (Exception ex) {
                log.warn("Unable to load IAM projects while building cloud-regions list: {}", ex.getMessage());
            }
        }

        Map<String, CloudRegionStatusVO> regionMap = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : REGION_DISPLAY_NAMES.entrySet()) {
            String regionId = entry.getKey();
            Optional<CloudProjectInfo> matched = matchProjectByRegion(projects, regionId);
            boolean active = regionId.equalsIgnoreCase(activeRegion);
            String projectId = matched.map(CloudProjectInfo::projectId).orElse(null);
            String projectName = matched.map(CloudProjectInfo::name).orElse(null);
            String source = matched.isPresent() ? SOURCE_IAM_AUTO_DISCOVERED : "UNAVAILABLE";
            if (active && explicitProjectConfigured && !StringUtils.hasText(projectId)) {
                projectId = hc.getProjectId().trim();
                projectName = regionId;
                source = SOURCE_CONFIGURED;
            } else if (active && explicitProjectConfigured) {
                source = SOURCE_CONFIGURED;
                projectId = hc.getProjectId().trim();
            }
            regionMap.put(regionId, CloudRegionStatusVO.builder()
                    .regionId(regionId)
                    .displayName(entry.getValue())
                    .projectId(projectId)
                    .projectName(projectName)
                    .projectSource(source)
                    .active(active)
                    .available(StringUtils.hasText(projectId))
                    .build());
        }

        for (CloudProjectInfo project : projects) {
            if (project == null || !StringUtils.hasText(project.name())) {
                continue;
            }
            String regionId = extractBaseRegion(project.name());
            if (!regionMap.containsKey(regionId)) {
                boolean active = regionId.equalsIgnoreCase(activeRegion);
                regionMap.put(regionId, CloudRegionStatusVO.builder()
                        .regionId(regionId)
                        .displayName(regionId)
                        .projectId(project.projectId())
                        .projectName(project.name())
                        .projectSource(active && explicitProjectConfigured ? SOURCE_CONFIGURED : SOURCE_IAM_AUTO_DISCOVERED)
                        .active(active)
                        .available(true)
                        .build());
            }
        }
        return new ArrayList<>(regionMap.values());
    }

    public static boolean isRealValue(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String lower = value.trim().toLowerCase(Locale.ROOT);
        return !lower.startsWith("<")
                && !lower.startsWith("replace")
                && !lower.contains("your-")
                && !lower.contains("change_me")
                && !lower.contains("placeholder")
                && !lower.equals("mock-ak")
                && !lower.equals("mock-sk");
    }

    private Optional<CloudProjectInfo> matchProjectByRegion(List<CloudProjectInfo> projects, String regionId) {
        if (projects == null || projects.isEmpty() || !StringUtils.hasText(regionId)) {
            return Optional.empty();
        }
        String target = regionId.trim().toLowerCase(Locale.ROOT);
        Optional<CloudProjectInfo> exact = projects.stream()
                .filter(p -> p != null && p.enabled() && StringUtils.hasText(p.name()))
                .filter(p -> p.name().trim().toLowerCase(Locale.ROOT).equals(target))
                .findFirst();
        if (exact.isPresent()) {
            return exact;
        }
        return projects.stream()
                .filter(p -> p != null && p.enabled() && StringUtils.hasText(p.name()))
                .filter(p -> p.name().trim().toLowerCase(Locale.ROOT).startsWith(target + "_"))
                .findFirst();
    }

    private List<String> extractAvailableRegions(List<CloudProjectInfo> projects) {
        if (projects == null || projects.isEmpty()) {
            return List.of();
        }
        return projects.stream()
                .filter(p -> p != null && p.enabled() && StringUtils.hasText(p.name()))
                .map(p -> extractBaseRegion(p.name()))
                .distinct()
                .toList();
    }

    private String extractBaseRegion(String projectName) {
        String trimmed = projectName.trim();
        int idx = trimmed.indexOf('_');
        return idx > 0 ? trimmed.substring(0, idx) : trimmed;
    }

    private boolean hasUsableAkSk(CloudProperties.HuaweiCloud hc) {
        return hc != null && isRealValue(hc.getAk()) && isRealValue(hc.getSk());
    }

    private boolean isMockMode() {
        return cloudProperties == null
                || !StringUtils.hasText(cloudProperties.getMode())
                || "mock".equalsIgnoreCase(cloudProperties.getMode().trim());
    }

    private String buildCacheKey() {
        String mode = cloudProperties != null && StringUtils.hasText(cloudProperties.getMode())
                ? cloudProperties.getMode().trim().toLowerCase(Locale.ROOT)
                : "mock";
        return IAM_PROJECTS_KEY_PREFIX + mode;
    }

    private static Map<String, String> createRegionCatalog() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("cn-north-4", "华北-北京四");
        map.put("cn-north-1", "华北-北京一");
        map.put("cn-north-9", "华北-乌兰察布一");
        map.put("cn-east-3", "华东-上海一");
        map.put("cn-east-2", "华东-上海二");
        map.put("cn-south-1", "华南-广州");
        map.put("cn-southwest-2", "西南-贵阳一");
        map.put("ap-southeast-1", "中国-香港");
        map.put("ap-southeast-3", "亚太-新加坡");
        return Map.copyOf(map);
    }
}
