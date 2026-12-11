package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.vo.AsyncTaskVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Set;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class EcsCacheService {

    public static final String TASK_KEY_PREFIX = "iaas:task:";
    public static final String ECS_LIST_KEY_PREFIX = "iaas:ecs:list:";
    private static final long TASK_TTL_SECONDS = 3600L;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final IaasProperties iaasProperties;

    public void cacheTask(AsyncTaskVO task) {
        if (task == null || !StringUtils.hasText(task.getTaskId())) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(task);
            stringRedisTemplate.opsForValue().set(
                    TASK_KEY_PREFIX + task.getTaskId(),
                    json,
                    TASK_TTL_SECONDS,
                    TimeUnit.SECONDS
            );
        } catch (Exception ex) {
            log.warn("Failed to cache task {} in Redis: {}", task.getTaskId(), ex.getMessage());
        }
    }

    public AsyncTaskVO getCachedTask(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            return null;
        }
        try {
            String json = stringRedisTemplate.opsForValue().get(TASK_KEY_PREFIX + taskId);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            return objectMapper.readValue(json, AsyncTaskVO.class);
        } catch (Exception ex) {
            log.warn("Failed to read cached task {} from Redis: {}", taskId, ex.getMessage());
            return null;
        }
    }

    public PageResult<EcsInstanceVO> getCachedEcsList(String cacheKey) {
        try {
            String json = stringRedisTemplate.opsForValue().get(cacheKey);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            return objectMapper.readValue(json, new TypeReference<PageResult<EcsInstanceVO>>() {
            });
        } catch (Exception ex) {
            log.warn("Failed to read cached ECS list {} from Redis: {}", cacheKey, ex.getMessage());
            return null;
        }
    }

    public void cacheEcsList(String cacheKey, PageResult<EcsInstanceVO> pageResult) {
        try {
            long ttl = iaasProperties.getCache() != null
                    ? iaasProperties.getCache().getEcsListTtlSeconds()
                    : 60L;
            if (ttl <= 0) {
                return;
            }
            String json = objectMapper.writeValueAsString(pageResult);
            stringRedisTemplate.opsForValue().set(cacheKey, json, ttl, TimeUnit.SECONDS);
        } catch (Exception ex) {
            log.warn("Failed to write ECS list cache {} to Redis: {}", cacheKey, ex.getMessage());
        }
    }

    public void evictAllEcsLists() {
        try {
            Set<String> keys = stringRedisTemplate.keys(ECS_LIST_KEY_PREFIX + "*");
            if (keys != null && !keys.isEmpty()) {
                stringRedisTemplate.delete(keys);
            }
        } catch (Exception ex) {
            log.warn("Failed to evict ECS list cache from Redis: {}", ex.getMessage());
        }
    }
}
