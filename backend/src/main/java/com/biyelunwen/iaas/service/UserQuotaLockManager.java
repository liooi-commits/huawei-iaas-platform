package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 统一保护同一用户的配额校验与扣减（ECS 自动分配 EIP、单独申请 EIP、ECS 变配），
 * 结合 JVM 内用户级 ReentrantLock 与 Redis 分布式锁，配合数据库行锁（FOR UPDATE）防止并发超发。
 */
@Slf4j
@Component
public class UserQuotaLockManager {

    public static final String QUOTA_LOCK_PREFIX = "iaas:lock:quota:";
    private static final long LOCK_TTL_SECONDS = 15L;
    private static final long ACQUIRE_TIMEOUT_MS = 5000L;
    private static final long RETRY_SLEEP_MS = 20L;

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private static final ConcurrentHashMap<Long, ReentrantLock> LOCAL_LOCKS = new ConcurrentHashMap<>();

    private final StringRedisTemplate stringRedisTemplate;

    public UserQuotaLockManager() {
        this(null);
    }

    @Autowired
    public UserQuotaLockManager(@Autowired(required = false) StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public <T> T executeWithUserLock(Long userId, Supplier<T> action) {
        if (userId == null) {
            return action.get();
        }
        ReentrantLock localLock = LOCAL_LOCKS.computeIfAbsent(userId, k -> new ReentrantLock());
        localLock.lock();
        String lockKey = QUOTA_LOCK_PREFIX + userId;
        String token = null;
        try {
            token = acquireRedisLockIfAvailable(lockKey);
            return action.get();
        } finally {
            try {
                if (token != null) {
                    releaseRedisLock(lockKey, token);
                }
            } finally {
                localLock.unlock();
            }
        }
    }

    public void runWithUserLock(Long userId, Runnable action) {
        executeWithUserLock(userId, () -> {
            action.run();
            return null;
        });
    }

    private String acquireRedisLockIfAvailable(String lockKey) {
        if (stringRedisTemplate == null) {
            return null;
        }
        ValueOperations<String, String> valueOps = stringRedisTemplate.opsForValue();
        if (valueOps == null) {
            return null;
        }
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + ACQUIRE_TIMEOUT_MS;
        while (true) {
            Boolean acquired = valueOps.setIfAbsent(lockKey, token, LOCK_TTL_SECONDS, TimeUnit.SECONDS);
            if (Boolean.TRUE.equals(acquired)) {
                return token;
            }
            if (System.currentTimeMillis() >= deadline) {
                throw new BusinessException(ErrorCode.CONFLICT, "当前账号配额操作并发繁忙，请稍后重试");
            }
            try {
                Thread.sleep(RETRY_SLEEP_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.CONFLICT, "等待配额锁被中断，请重试");
            }
        }
    }

    private void releaseRedisLock(String lockKey, String token) {
        try {
            Long deleted = stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(lockKey), token);
            if (deleted == null) {
                ValueOperations<String, String> valueOps = stringRedisTemplate.opsForValue();
                if (valueOps != null && token.equals(valueOps.get(lockKey))) {
                    stringRedisTemplate.delete(lockKey);
                }
            }
        } catch (Exception ex) {
            log.warn("Release quota Redis lock failed for key={}: {}", lockKey, ex.getMessage());
        }
    }
}
