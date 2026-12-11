package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudApiLog;
import com.biyelunwen.iaas.mapper.CloudApiLogMapper;
import com.biyelunwen.iaas.vo.CloudApiLogVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class CloudApiLogService {

    private static final int MAX_ERROR_MESSAGE_LEN = 500;
    private static final Pattern SENSITIVE_KV_PATTERN = Pattern.compile(
            "(?i)(ak|sk|access[_-]?key|secret[_-]?key|password|admin[_-]?pass|new[_-]?password|token|authorization)\\s*[:=]\\s*[^\\s,;\"'}\\]]+"
    );

    private final CloudApiLogMapper cloudApiLogMapper;
    private final IaasProperties iaasProperties;
    private final CloudProperties cloudProperties;

    public CloudApiLogService(CloudApiLogMapper cloudApiLogMapper,
                              IaasProperties iaasProperties) {
        this(cloudApiLogMapper, iaasProperties, new CloudProperties());
    }

    @Async("cloudTaskExecutor")
    public void recordAsync(CloudApiLog entry) {
        if (entry == null || cloudApiLogMapper == null) {
            return;
        }
        try {
            if (entry.getCreatedAt() == null) {
                entry.setCreatedAt(LocalDateTime.now());
            }
            if (entry.getRetryCount() == null) {
                entry.setRetryCount(0);
            }
            if (entry.getLatencyMs() == null) {
                entry.setLatencyMs(0L);
            }
            entry.setErrorMessage(sanitizeErrorMessage(entry.getErrorMessage()));
            cloudApiLogMapper.insert(entry);
        } catch (Exception ex) {
            log.warn("Failed to persist cloud API log ({}.{}): {}",
                    entry.getServiceName(), entry.getOperation(), ex.getMessage());
        }
    }

    public PageResult<CloudApiLogVO> listLogs(long pageNum,
                                            long pageSize,
                                            String serviceName,
                                            Boolean success,
                                            String keyword,
                                            LocalDateTime startTime,
                                            LocalDateTime endTime) {
        long safePageNum = Math.max(1L, pageNum);
        long safePageSize = Math.min(100L, Math.max(1L, pageSize));

        QueryWrapper<CloudApiLog> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(serviceName)) {
            wrapper.eq("service_name", serviceName.trim().toUpperCase(Locale.ROOT));
        }
        if (success != null) {
            wrapper.eq("success", success);
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like("operation", trimmed)
                    .or().like("request_id", trimmed)
                    .or().like("error_code", trimmed)
                    .or().like("error_message", trimmed)
                    .or().like("triggered_by", trimmed));
        }
        if (startTime != null) {
            wrapper.ge("created_at", startTime);
        }
        if (endTime != null) {
            wrapper.le("created_at", endTime);
        }
        wrapper.orderByDesc("created_at").orderByDesc("id");

        Page<CloudApiLog> page = cloudApiLogMapper.selectPage(new Page<>(safePageNum, safePageSize), wrapper);
        List<CloudApiLogVO> records = page.getRecords() != null
                ? page.getRecords().stream().map(this::toVO).toList()
                : List.of();
        return new PageResult<>(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    @Scheduled(cron = "${iaas.cloud-log.cleanup-cron:0 30 3 * * ?}")
    public void runScheduledCleanup() {
        int deleted = cleanupExpiredAndExcess(LocalDateTime.now());
        if (deleted > 0) {
            log.info("Cleaned up {} expired or excess cloud_api_log rows", deleted);
        }
    }

    public int cleanupExpiredAndExcess(LocalDateTime now) {
        if (cloudApiLogMapper == null) {
            return 0;
        }
        IaasProperties.CloudLog logProps = iaasProperties != null && iaasProperties.getCloudLog() != null
                ? iaasProperties.getCloudLog()
                : new IaasProperties.CloudLog();
        int retentionDays = Math.max(1, logProps.getRetentionDays());
        long maxRows = Math.max(100L, logProps.getMaxRows());
        LocalDateTime referenceNow = now != null ? now : LocalDateTime.now();

        int deletedTotal = 0;
        LocalDateTime cutoff = referenceNow.minusDays(retentionDays);
        deletedTotal += cloudApiLogMapper.delete(
                new QueryWrapper<CloudApiLog>().lt("created_at", cutoff)
        );

        Long remaining = cloudApiLogMapper.selectCount(new QueryWrapper<>());
        if (remaining != null && remaining > maxRows) {
            long excess = remaining - maxRows;
            long batchLimit = Math.min(excess, 5000L);
            List<CloudApiLog> oldest = cloudApiLogMapper.selectList(
                    new QueryWrapper<CloudApiLog>()
                            .select("id")
                            .orderByAsc("created_at").orderByAsc("id")
                            .last("LIMIT " + batchLimit)
            );
            if (oldest != null && !oldest.isEmpty()) {
                List<Long> ids = oldest.stream().map(CloudApiLog::getId).filter(java.util.Objects::nonNull).toList();
                if (!ids.isEmpty()) {
                    deletedTotal += cloudApiLogMapper.deleteBatchIds(ids);
                }
            }
        }
        return deletedTotal;
    }

    public String sanitizeErrorMessage(String rawMessage) {
        if (!StringUtils.hasText(rawMessage)) {
            return null;
        }
        String sanitized = rawMessage.trim();
        if (cloudProperties != null && cloudProperties.getHuaweicloud() != null) {
            String ak = cloudProperties.getHuaweicloud().getAk();
            String sk = cloudProperties.getHuaweicloud().getSk();
            if (StringUtils.hasText(ak) && ak.length() >= 4) {
                sanitized = sanitized.replace(ak, "***");
            }
            if (StringUtils.hasText(sk) && sk.length() >= 4) {
                sanitized = sanitized.replace(sk, "***");
            }
        }
        sanitized = SENSITIVE_KV_PATTERN.matcher(sanitized).replaceAll("$1=***");
        if (sanitized.length() > MAX_ERROR_MESSAGE_LEN) {
            return sanitized.substring(0, MAX_ERROR_MESSAGE_LEN);
        }
        return sanitized;
    }

    private CloudApiLogVO toVO(CloudApiLog entity) {
        return CloudApiLogVO.builder()
                .id(entity.getId())
                .serviceName(entity.getServiceName())
                .operation(entity.getOperation())
                .region(entity.getRegion())
                .cloudMode(entity.getCloudMode())
                .success(entity.getSuccess())
                .httpStatus(entity.getHttpStatus())
                .errorCode(entity.getErrorCode())
                .errorCategory(entity.getErrorCategory())
                .errorMessage(entity.getErrorMessage())
                .requestId(entity.getRequestId())
                .retryCount(entity.getRetryCount())
                .latencyMs(entity.getLatencyMs())
                .triggeredBy(entity.getTriggeredBy())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
