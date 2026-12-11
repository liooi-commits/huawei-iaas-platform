package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class MockLoadProfileService {

    public static final String REDIS_KEY_PREFIX = "iaas:mock:load:";
    public static final long DEFAULT_TTL_SECONDS = 600L;
    public static final Set<String> SUPPORTED_PROFILES = Set.of(
            "NORMAL",
            "CPU_SPIKE",
            "DISK_IO_SPIKE",
            "NET_SPIKE"
    );

    private final StringRedisTemplate stringRedisTemplate;
    private final Map<Long, String> fallbackProfiles = new ConcurrentHashMap<>();

    public String validateProfile(String profile) {
        if (!StringUtils.hasText(profile)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模拟负载类型不能为空");
        }
        String normalized = profile.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_PROFILES.contains(normalized)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的模拟负载类型: " + profile + "，仅支持 " + SUPPORTED_PROFILES);
        }
        return normalized;
    }

    public String getProfile(Long ecsId) {
        if (ecsId == null) {
            return "NORMAL";
        }
        try {
            String value = stringRedisTemplate.opsForValue().get(REDIS_KEY_PREFIX + ecsId);
            if (StringUtils.hasText(value) && SUPPORTED_PROFILES.contains(value.trim().toUpperCase(Locale.ROOT))) {
                return value.trim().toUpperCase(Locale.ROOT);
            }
        } catch (Exception ex) {
            log.warn("Failed to read mock load profile for ecsId={} from Redis: {}", ecsId, ex.getMessage());
        }
        return fallbackProfiles.getOrDefault(ecsId, "NORMAL");
    }

    public String setProfile(Long ecsId, String profile) {
        String normalized = validateProfile(profile);
        fallbackProfiles.put(ecsId, normalized);
        try {
            stringRedisTemplate.opsForValue().set(
                    REDIS_KEY_PREFIX + ecsId,
                    normalized,
                    DEFAULT_TTL_SECONDS,
                    TimeUnit.SECONDS
            );
        } catch (Exception ex) {
            log.warn("Failed to store mock load profile for ecsId={} in Redis: {}", ecsId, ex.getMessage());
        }
        return normalized;
    }
}
