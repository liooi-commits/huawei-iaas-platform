package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCatalogClient;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.vo.AvailabilityZoneVO;
import com.biyelunwen.iaas.vo.FlavorOptionVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class CloudCatalogService {

    public static final String CATALOG_KEY_PREFIX = "iaas:cloud:catalog:";

    private final CloudCatalogClient cloudCatalogClient;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final CloudProperties cloudProperties;
    private final IaasProperties iaasProperties;

    public List<AvailabilityZoneVO> getAvailabilityZones(boolean forceRefresh) {
        String key = buildKey("az");
        return getOrLoad(key, new TypeReference<>() {
        }, cloudCatalogClient::listAvailabilityZones, forceRefresh);
    }

    public List<ImageOptionVO> getPublicImages(boolean forceRefresh) {
        String key = buildKey("images");
        return getOrLoad(key, new TypeReference<>() {
        }, cloudCatalogClient::listPublicImages, forceRefresh);
    }

    public List<FlavorOptionVO> getOfficialFlavors(String availabilityZone, boolean forceRefresh) {
        String azSuffix = StringUtils.hasText(availabilityZone) ? availabilityZone.trim() : "default";
        String key = buildKey("flavors:" + azSuffix);
        return getOrLoad(key, new TypeReference<>() {
        }, () -> cloudCatalogClient.listOfficialFlavors(availabilityZone), forceRefresh);
    }

    private <T> List<T> getOrLoad(String cacheKey,
                                  TypeReference<List<T>> typeRef,
                                  Supplier<List<T>> loader,
                                  boolean forceRefresh) {
        if (!forceRefresh && stringRedisTemplate != null && objectMapper != null) {
            try {
                String cached = stringRedisTemplate.opsForValue().get(cacheKey);
                if (StringUtils.hasText(cached)) {
                    return objectMapper.readValue(cached, typeRef);
                }
            } catch (Exception ex) {
                log.warn("Failed to read cloud catalog cache {} from Redis: {}", cacheKey, ex.getMessage());
            }
        }

        List<T> loaded = loader.get();
        if (loaded != null && stringRedisTemplate != null && objectMapper != null) {
            try {
                long ttl = iaasProperties.getCache() != null
                        ? iaasProperties.getCache().getCloudCatalogTtlSeconds()
                        : 300L;
                if (ttl > 0) {
                    stringRedisTemplate.opsForValue().set(
                            cacheKey,
                            objectMapper.writeValueAsString(loaded),
                            ttl,
                            TimeUnit.SECONDS
                    );
                }
            } catch (Exception ex) {
                log.warn("Failed to write cloud catalog cache {} to Redis: {}", cacheKey, ex.getMessage());
            }
        }
        return loaded != null ? loaded : List.of();
    }

    private String buildKey(String suffix) {
        String mode = cloudProperties.getMode() != null ? cloudProperties.getMode().trim().toLowerCase() : "mock";
        String region = (cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion()))
                ? cloudProperties.getHuaweicloud().getRegion().trim()
                : "cn-north-4";
        return CATALOG_KEY_PREFIX + mode + ":" + region + ":" + suffix;
    }
}
