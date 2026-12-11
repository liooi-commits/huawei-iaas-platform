package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudPricingClient;
import com.biyelunwen.iaas.cloud.CloudPricingClient.PriceQuoteResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class CloudPricingService {

    public static final String PRICING_KEY_PREFIX = "iaas:cloud:pricing:";
    public static final String BALANCE_KEY_PREFIX = "iaas:cloud:bss:balance:";

    private final CloudPricingClient cloudPricingClient;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final CloudProperties cloudProperties;
    private final IaasProperties iaasProperties;

    public CloudPricingService(CloudPricingClient cloudPricingClient, CloudProperties cloudProperties) {
        this(cloudPricingClient, null, null, cloudProperties, new IaasProperties());
    }

    public PriceQuoteResult quoteEcsComputeHourly(String flavorId, int vcpu, int memoryGb) {
        String region = resolveRegion();
        String specKey = StringUtils.hasText(flavorId)
                ? flavorId.trim().toLowerCase(Locale.ROOT)
                : ("custom-" + vcpu + "c" + memoryGb + "g");
        return getOrQuote(
                buildKey(region, "ecs", specKey),
                () -> cloudPricingClient.quoteEcsComputeHourly(flavorId, vcpu, memoryGb, region)
        );
    }

    public PriceQuoteResult quoteDiskHourly(String diskType, int sizeGb) {
        String region = resolveRegion();
        String normalizedType = StringUtils.hasText(diskType)
                ? diskType.trim().toUpperCase(Locale.ROOT)
                : "GPSSD";
        return getOrQuote(
                buildKey(region, "disk", normalizedType + ":" + Math.max(0, sizeGb)),
                () -> cloudPricingClient.quoteDiskHourly(normalizedType, sizeGb, region)
        );
    }

    public PriceQuoteResult quoteEipHourly(int bandwidthMbps) {
        String region = resolveRegion();
        int bw = Math.max(1, bandwidthMbps);
        return getOrQuote(
                buildKey(region, "eip", String.valueOf(bw)),
                () -> cloudPricingClient.quoteEipHourly(bw, region)
        );
    }

    public CloudAccountBalanceVO getAccountBalance() {
        String mode = resolveMode();
        String cacheKey = BALANCE_KEY_PREFIX + mode;
        if (stringRedisTemplate != null && objectMapper != null) {
            try {
                String cachedJson = stringRedisTemplate.opsForValue().get(cacheKey);
                if (StringUtils.hasText(cachedJson)) {
                    CloudAccountBalanceVO cached = objectMapper.readValue(cachedJson, CloudAccountBalanceVO.class);
                    if (cached != null
                            && CloudAccountBalanceVO.STATUS_AVAILABLE.equals(cached.getStatus())
                            && cached.getAvailableAmount() != null) {
                        cached.setFromCache(true);
                        return cached;
                    }
                }
            } catch (Exception ex) {
                log.warn("Failed to read BSS balance cache {} from Redis: {}", cacheKey, ex.getMessage());
            }
        }

        CloudAccountBalanceVO result = cloudPricingClient.queryAccountBalance();
        if (result != null
                && CloudAccountBalanceVO.STATUS_AVAILABLE.equals(result.getStatus())
                && result.getAvailableAmount() != null
                && stringRedisTemplate != null
                && objectMapper != null) {
            try {
                long ttl = (iaasProperties != null && iaasProperties.getCache() != null)
                        ? iaasProperties.getCache().getCloudBssBalanceTtlSeconds()
                        : 300L;
                if (ttl > 0) {
                    stringRedisTemplate.opsForValue().set(
                            cacheKey,
                            objectMapper.writeValueAsString(result),
                            ttl,
                            TimeUnit.SECONDS
                    );
                }
            } catch (Exception ex) {
                log.warn("Failed to write BSS balance cache {} to Redis: {}", cacheKey, ex.getMessage());
            }
        }
        return result;
    }

    private String resolveMode() {
        if (cloudProperties != null && StringUtils.hasText(cloudProperties.getMode())) {
            return cloudProperties.getMode().trim().toLowerCase(Locale.ROOT);
        }
        return "mock";
    }

    private PriceQuoteResult getOrQuote(String cacheKey, Supplier<PriceQuoteResult> loader) {
        if (stringRedisTemplate != null && objectMapper != null) {
            try {
                String cached = stringRedisTemplate.opsForValue().get(cacheKey);
                if (StringUtils.hasText(cached)) {
                    PriceQuoteResult parsed = objectMapper.readValue(cached, PriceQuoteResult.class);
                    if (parsed != null && parsed.hourlyPrice() != null) {
                        return parsed;
                    }
                }
            } catch (Exception ex) {
                log.warn("Failed to read cloud pricing cache {} from Redis: {}", cacheKey, ex.getMessage());
            }
        }

        PriceQuoteResult quoted = loader.get();
        if (quoted != null && quoted.isLiveBss() && stringRedisTemplate != null && objectMapper != null) {
            try {
                long ttl = (iaasProperties != null && iaasProperties.getCache() != null)
                        ? iaasProperties.getCache().getCloudPricingTtlSeconds()
                        : 1800L;
                if (ttl > 0) {
                    stringRedisTemplate.opsForValue().set(
                            cacheKey,
                            objectMapper.writeValueAsString(quoted),
                            ttl,
                            TimeUnit.SECONDS
                    );
                }
            } catch (Exception ex) {
                log.warn("Failed to write cloud pricing cache {} to Redis: {}", cacheKey, ex.getMessage());
            }
        }
        return quoted;
    }

    private String buildKey(String region, String kind, String specKey) {
        String mode = (cloudProperties != null && StringUtils.hasText(cloudProperties.getMode()))
                ? cloudProperties.getMode().trim().toLowerCase(Locale.ROOT)
                : "mock";
        return PRICING_KEY_PREFIX + mode + ":" + region + ":" + kind + ":" + specKey;
    }

    private String resolveRegion() {
        if (cloudProperties != null && cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion())) {
            return cloudProperties.getHuaweicloud().getRegion().trim();
        }
        return "cn-north-4";
    }
}
