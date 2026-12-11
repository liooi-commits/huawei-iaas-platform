package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.CloudCesClient.CesQueryContext;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.CesMetricSupport.RangeSpec;
import com.biyelunwen.iaas.vo.EcsMetricsVO;
import com.biyelunwen.iaas.vo.MetricSeriesVO;
import com.biyelunwen.iaas.vo.MockLoadProfileVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class CesMonitorService {

    public static final String CES_METRICS_KEY_PREFIX = "iaas:ces:metrics:";

    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudCesClient cloudCesClient;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final IaasProperties iaasProperties;
    private final MockLoadProfileService mockLoadProfileService;
    private final CloudProperties cloudProperties;

    public CesMonitorService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                             CloudCesClient cloudCesClient,
                             StringRedisTemplate stringRedisTemplate,
                             ObjectMapper objectMapper,
                             IaasProperties iaasProperties) {
        this(
                cloudEcsInstanceMapper,
                cloudCesClient,
                stringRedisTemplate,
                objectMapper,
                iaasProperties,
                new MockLoadProfileService(stringRedisTemplate),
                new CloudProperties()
        );
    }

    @Autowired
    public CesMonitorService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                             CloudCesClient cloudCesClient,
                             StringRedisTemplate stringRedisTemplate,
                             ObjectMapper objectMapper,
                             IaasProperties iaasProperties,
                             MockLoadProfileService mockLoadProfileService,
                             CloudProperties cloudProperties) {
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.cloudCesClient = cloudCesClient;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.iaasProperties = iaasProperties;
        this.mockLoadProfileService = mockLoadProfileService;
        this.cloudProperties = cloudProperties;
    }

    public EcsMetricsVO getEcsMetrics(Long ecsId, String range, boolean forceRefresh) {
        RangeSpec rangeSpec = CesMetricSupport.requireRange(range);
        CloudEcsInstance ecs = requireAccessibleEcs(ecsId, "无权查看其他用户的云主机监控指标");

        if ("DELETED".equalsIgnoreCase(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云主机已删除，无法查询监控指标");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime rangeStart = now.minusSeconds(rangeSpec.durationSeconds());
        LocalDateTime monitoringStartAt = (ecs.getCreatedAt() != null && ecs.getCreatedAt().isAfter(rangeStart))
                ? ecs.getCreatedAt()
                : rangeStart;
        String activeProfile = mockLoadProfileService.getProfile(ecsId);

        if (!"RUNNING".equalsIgnoreCase(ecs.getStatus())) {
            List<MetricSeriesVO> zeroMetrics = ecs.getCreatedAt() != null
                    ? CesMetricSupport.buildZeroMetrics(rangeSpec, System.currentTimeMillis(), ecs.getCreatedAt())
                    : CesMetricSupport.buildZeroMetrics(rangeSpec, System.currentTimeMillis());
            return EcsMetricsVO.builder()
                    .ecsId(ecs.getId())
                    .cloudInstanceId(ecs.getCloudInstanceId())
                    .instanceName(ecs.getInstanceName())
                    .status(ecs.getStatus())
                    .range(rangeSpec.key())
                    .fetchedAt(now)
                    .createdAt(ecs.getCreatedAt())
                    .monitoringStartAt(monitoringStartAt)
                    .mockLoadProfile(activeProfile)
                    .metrics(zeroMetrics)
                    .build();
        }

        String cacheKey = CES_METRICS_KEY_PREFIX + ecsId + ":" + rangeSpec.key();
        if (!forceRefresh) {
            EcsMetricsVO cached = readFromCache(cacheKey);
            if (cached != null) {
                return cached;
            }
        }

        List<MetricSeriesVO> metrics;
        if (ecs.getCreatedAt() == null
                && ecs.getLastStartedAt() == null
                && "NORMAL".equalsIgnoreCase(activeProfile)) {
            metrics = cloudCesClient.queryEcsMetrics(
                    ecs.getCloudInstanceId(),
                    ecs.getInstanceName(),
                    rangeSpec.key()
            );
        } else {
            CesQueryContext ctx = new CesQueryContext(
                    ecs.getCreatedAt(),
                    ecs.getLastStartedAt(),
                    ecs.getStatus(),
                    activeProfile
            );
            metrics = cloudCesClient.queryEcsMetrics(
                    ecs.getCloudInstanceId(),
                    ecs.getInstanceName(),
                    rangeSpec.key(),
                    ctx
            );
        }

        EcsMetricsVO result = EcsMetricsVO.builder()
                .ecsId(ecs.getId())
                .cloudInstanceId(ecs.getCloudInstanceId())
                .instanceName(ecs.getInstanceName())
                .status(ecs.getStatus())
                .range(rangeSpec.key())
                .fetchedAt(now)
                .createdAt(ecs.getCreatedAt())
                .monitoringStartAt(monitoringStartAt)
                .mockLoadProfile(activeProfile)
                .metrics(metrics)
                .build();

        writeToCache(cacheKey, result);
        return result;
    }

    public MockLoadProfileVO getMockLoadProfile(Long ecsId) {
        requireAccessibleEcs(ecsId, "无权操作其他用户的模拟负载配置");
        boolean mockEnabled = cloudProperties == null || !"huaweicloud".equalsIgnoreCase(cloudProperties.getMode());
        return MockLoadProfileVO.builder()
                .ecsId(ecsId)
                .profile(mockLoadProfileService.getProfile(ecsId))
                .mockModeEnabled(mockEnabled)
                .build();
    }

    public MockLoadProfileVO injectMockLoadProfile(Long ecsId, String profile) {
        CloudEcsInstance ecs = requireAccessibleEcs(ecsId, "无权操作其他用户的模拟负载配置");
        if ("DELETED".equalsIgnoreCase(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云主机已删除，无法注入模拟负载");
        }
        if (cloudProperties != null && "huaweicloud".equalsIgnoreCase(cloudProperties.getMode())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "仅 Mock 模式支持注入模拟负载曲线");
        }
        String normalized = mockLoadProfileService.setProfile(ecsId, profile);
        evictMetricsCache(ecsId);
        return MockLoadProfileVO.builder()
                .ecsId(ecsId)
                .profile(normalized)
                .mockModeEnabled(true)
                .build();
    }

    public void evictMetricsCache(Long ecsId) {
        if (ecsId == null) {
            return;
        }
        try {
            Set<String> keys = stringRedisTemplate.keys(CES_METRICS_KEY_PREFIX + ecsId + ":*");
            if (keys != null && !keys.isEmpty()) {
                stringRedisTemplate.delete(keys);
            }
        } catch (Exception ex) {
            log.warn("Failed to evict CES metrics cache for ecsId={}: {}", ecsId, ex.getMessage());
        }
    }

    private CloudEcsInstance requireAccessibleEcs(Long ecsId, String forbiddenMessage) {
        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(ecsId);
        if (ecs == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "目标云主机不存在");
        }
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        if (!isAdmin && !ecs.getUserId().equals(currentUser.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, forbiddenMessage);
        }
        return ecs;
    }

    private EcsMetricsVO readFromCache(String cacheKey) {
        try {
            String json = stringRedisTemplate.opsForValue().get(cacheKey);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            return objectMapper.readValue(json, EcsMetricsVO.class);
        } catch (Exception ex) {
            log.warn("Failed to read CES metrics cache {} from Redis: {}", cacheKey, ex.getMessage());
            return null;
        }
    }

    private void writeToCache(String cacheKey, EcsMetricsVO vo) {
        try {
            long ttl = iaasProperties.getCache() != null
                    ? iaasProperties.getCache().getCesMetricsTtlSeconds()
                    : 30L;
            if (ttl <= 0) {
                return;
            }
            String json = objectMapper.writeValueAsString(vo);
            stringRedisTemplate.opsForValue().set(cacheKey, json, ttl, TimeUnit.SECONDS);
        } catch (Exception ex) {
            log.warn("Failed to write CES metrics cache {} to Redis: {}", cacheKey, ex.getMessage());
        }
    }
}
