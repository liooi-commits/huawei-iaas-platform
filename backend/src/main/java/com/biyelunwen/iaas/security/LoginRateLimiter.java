package com.biyelunwen.iaas.security;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 登录失败限流器（账号 + IP 双维度）：
 * <ul>
 *   <li>参数全部可通过 iaas.security.login-rate-limit.* 配置</li>
 *   <li>mock 演示模式使用更宽松阈值与较短锁定时长，避免本地演示/Postman 负向用例误锁</li>
 * </ul>
 */
@Component
public class LoginRateLimiter {

    public static final String LOGIN_FAIL_USER_PREFIX = "iaas:auth:login_fail:user:";
    public static final String LOGIN_FAIL_IP_PREFIX = "iaas:auth:login_fail:ip:";
    public static final String LOGIN_LOCK_USER_PREFIX = "iaas:auth:login_lock:user:";
    public static final String LOGIN_LOCK_IP_PREFIX = "iaas:auth:login_lock:ip:";

    private final IaasProperties iaasProperties;
    private final CloudProperties cloudProperties;
    private final StringRedisTemplate stringRedisTemplate;

    private final ConcurrentHashMap<String, ExpiringCounter> localCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> localLocks = new ConcurrentHashMap<>();

    public LoginRateLimiter(IaasProperties iaasProperties,
                            CloudProperties cloudProperties,
                            @Autowired(required = false) StringRedisTemplate stringRedisTemplate) {
        this.iaasProperties = iaasProperties != null ? iaasProperties : new IaasProperties();
        this.cloudProperties = cloudProperties != null ? cloudProperties : new CloudProperties();
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void checkAllowed(String username, String clientIp) {
        IaasProperties.LoginRateLimit cfg = config();
        if (!cfg.isEnabled()) {
            return;
        }
        String normalizedUser = normalizeUsername(username);
        String normalizedIp = normalizeIp(clientIp);

        long userRemain = remainingLockSeconds(LOGIN_LOCK_USER_PREFIX + normalizedUser);
        if (userRemain > 0) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS,
                    "登录失败次数过多，该账号已临时锁定，请 " + userRemain + " 秒后重试");
        }
        if (StringUtils.hasText(normalizedIp)) {
            long ipRemain = remainingLockSeconds(LOGIN_LOCK_IP_PREFIX + normalizedIp);
            if (ipRemain > 0) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS,
                        "当前 IP 登录失败次数过多，请 " + ipRemain + " 秒后重试");
            }
        }
    }

    public void recordFailure(String username, String clientIp) {
        IaasProperties.LoginRateLimit cfg = config();
        if (!cfg.isEnabled()) {
            return;
        }
        boolean isMock = isMockMode();
        int maxFailures = Math.max(1, isMock ? cfg.getMockMaxFailures() : cfg.getMaxFailures());
        long windowSeconds = Math.max(1L, cfg.getWindowSeconds());
        long lockSeconds = Math.max(1L, isMock ? cfg.getMockLockSeconds() : cfg.getLockSeconds());

        String normalizedUser = normalizeUsername(username);
        recordDimensionFailure(
                LOGIN_FAIL_USER_PREFIX + normalizedUser,
                LOGIN_LOCK_USER_PREFIX + normalizedUser,
                maxFailures,
                windowSeconds,
                lockSeconds
        );

        String normalizedIp = normalizeIp(clientIp);
        if (StringUtils.hasText(normalizedIp)) {
            recordDimensionFailure(
                    LOGIN_FAIL_IP_PREFIX + normalizedIp,
                    LOGIN_LOCK_IP_PREFIX + normalizedIp,
                    maxFailures,
                    windowSeconds,
                    lockSeconds
            );
        }
    }

    public void recordSuccess(String username, String clientIp) {
        String normalizedUser = normalizeUsername(username);
        clearKey(LOGIN_FAIL_USER_PREFIX + normalizedUser);
        clearKey(LOGIN_LOCK_USER_PREFIX + normalizedUser);

        String normalizedIp = normalizeIp(clientIp);
        if (StringUtils.hasText(normalizedIp)) {
            clearKey(LOGIN_FAIL_IP_PREFIX + normalizedIp);
            clearKey(LOGIN_LOCK_IP_PREFIX + normalizedIp);
        }
    }

    private void recordDimensionFailure(String failKey,
                                        String lockKey,
                                        int maxFailures,
                                        long windowSeconds,
                                        long lockSeconds) {
        ValueOperations<String, String> ops = redisValueOps();
        if (ops != null) {
            Long count = ops.increment(failKey);
            if (count != null && count == 1L) {
                stringRedisTemplate.expire(failKey, windowSeconds, TimeUnit.SECONDS);
            }
            if (count != null && count >= maxFailures) {
                ops.set(lockKey, "1", lockSeconds, TimeUnit.SECONDS);
                stringRedisTemplate.delete(failKey);
            }
            return;
        }

        long now = System.currentTimeMillis();
        ExpiringCounter counter = localCounters.compute(failKey, (k, existing) -> {
            if (existing == null || existing.expiresAtMs <= now) {
                return new ExpiringCounter(1, now + windowSeconds * 1000L);
            }
            existing.count++;
            return existing;
        });
        if (counter.count >= maxFailures) {
            localLocks.put(lockKey, now + lockSeconds * 1000L);
            localCounters.remove(failKey);
        }
    }

    private long remainingLockSeconds(String lockKey) {
        ValueOperations<String, String> ops = redisValueOps();
        if (ops != null) {
            String locked = ops.get(lockKey);
            if (!StringUtils.hasText(locked)) {
                return 0L;
            }
            Long ttl = stringRedisTemplate.getExpire(lockKey, TimeUnit.SECONDS);
            return (ttl != null && ttl > 0) ? ttl : 1L;
        }

        Long untilMs = localLocks.get(lockKey);
        if (untilMs == null) {
            return 0L;
        }
        long remainMs = untilMs - System.currentTimeMillis();
        if (remainMs <= 0) {
            localLocks.remove(lockKey, untilMs);
            return 0L;
        }
        return (remainMs + 999L) / 1000L;
    }

    private void clearKey(String key) {
        if (redisValueOps() != null) {
            stringRedisTemplate.delete(key);
        } else {
            localCounters.remove(key);
            localLocks.remove(key);
        }
    }

    private ValueOperations<String, String> redisValueOps() {
        return stringRedisTemplate != null ? stringRedisTemplate.opsForValue() : null;
    }

    private IaasProperties.LoginRateLimit config() {
        return iaasProperties.getSecurity() != null && iaasProperties.getSecurity().getLoginRateLimit() != null
                ? iaasProperties.getSecurity().getLoginRateLimit()
                : new IaasProperties.LoginRateLimit();
    }

    private boolean isMockMode() {
        return cloudProperties.getMode() == null || "mock".equalsIgnoreCase(cloudProperties.getMode().trim());
    }

    private String normalizeUsername(String username) {
        return StringUtils.hasText(username) ? username.trim().toLowerCase(Locale.ROOT) : "_anonymous_";
    }

    private String normalizeIp(String clientIp) {
        return StringUtils.hasText(clientIp) ? clientIp.trim() : null;
    }

    private static final class ExpiringCounter {
        int count;
        final long expiresAtMs;

        ExpiringCounter(int count, long expiresAtMs) {
            this.count = count;
            this.expiresAtMs = expiresAtMs;
        }
    }
}
