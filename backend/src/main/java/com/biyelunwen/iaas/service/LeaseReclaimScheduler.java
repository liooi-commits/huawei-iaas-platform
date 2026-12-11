package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class LeaseReclaimScheduler {

    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudEcsClient cloudEcsClient;
    private final EcsCacheService ecsCacheService;
    private final SysAuditLogMapper sysAuditLogMapper;
    private final IaasProperties iaasProperties;

    @Scheduled(cron = "${iaas.scheduler.lease-reclaim-cron:0 0/5 * * * ?}")
    public void runLeaseReclaimCheck() {
        if (iaasProperties.getScheduler() != null && !iaasProperties.getScheduler().isLeaseReclaimEnabled()) {
            return;
        }
        reclaimExpiredLeases(LocalDateTime.now());
    }

    public int reclaimExpiredLeases(LocalDateTime now) {
        List<CloudEcsInstance> expired = cloudEcsInstanceMapper.selectList(
                new LambdaQueryWrapper<CloudEcsInstance>()
                        .isNotNull(CloudEcsInstance::getLeaseExpireAt)
                        .le(CloudEcsInstance::getLeaseExpireAt, now)
                        .notIn(CloudEcsInstance::getStatus, "DELETED", "DELETING", "CREATING")
        );
        if (expired == null || expired.isEmpty()) {
            return 0;
        }

        int processed = 0;
        for (CloudEcsInstance instance : expired) {
            if (instance.getLeaseExpireAt() == null || instance.getLeaseExpireAt().isAfter(now)) {
                continue;
            }
            if ("DELETED".equalsIgnoreCase(instance.getStatus())
                    || "DELETING".equalsIgnoreCase(instance.getStatus())
                    || "CREATING".equalsIgnoreCase(instance.getStatus())) {
                continue;
            }

            boolean deleteAction = "DELETE".equalsIgnoreCase(instance.getLeaseAction());
            String auditAction = deleteAction ? "LEASE_EXPIRE_DELETE" : "LEASE_EXPIRE_STOP";
            long startNs = System.nanoTime();
            String auditStatus = "SUCCESS";
            int responseCode = 200;
            String errorMsg = null;

            try {
                if (deleteAction) {
                    if (StringUtils.hasText(instance.getCloudInstanceId())
                            && !instance.getCloudInstanceId().startsWith("pending-")) {
                        cloudEcsClient.deleteInstance(instance.getCloudInstanceId());
                    }
                    instance.setStatus("DELETED");
                    instance.setLeaseExpireAt(null);
                    instance.setUpdatedAt(now);
                    cloudEcsInstanceMapper.updateById(instance);
                    processed++;
                } else {
                    if ("RUNNING".equalsIgnoreCase(instance.getStatus())) {
                        cloudEcsClient.stopInstance(instance.getCloudInstanceId());
                        instance.setStatus("STOPPED");
                    }
                    instance.setLeaseExpireAt(null);
                    instance.setUpdatedAt(now);
                    cloudEcsInstanceMapper.updateById(instance);
                    processed++;
                }
            } catch (Exception ex) {
                auditStatus = "FAIL";
                responseCode = 502;
                errorMsg = ex.getMessage();
                log.warn("Lease reclaim failed for instanceId={}, action={}: {}",
                        instance.getId(), auditAction, ex.getMessage());
            } finally {
                recordSystemAudit(instance, auditAction, auditStatus, responseCode, errorMsg,
                        Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L));
            }
        }

        if (processed > 0) {
            ecsCacheService.evictAllEcsLists();
        }
        return processed;
    }

    private void recordSystemAudit(CloudEcsInstance instance,
                                   String action,
                                   String status,
                                   int responseCode,
                                   String errorMsg,
                                   long costMs) {
        try {
            SysAuditLog audit = new SysAuditLog();
            audit.setUserId(instance.getUserId());
            audit.setUsername("system-scheduler");
            audit.setModule("ECS");
            audit.setAction(action);
            audit.setTargetType("ECS");
            audit.setTargetId(String.valueOf(instance.getId()));
            audit.setRequestMethod("SCHEDULER");
            audit.setRequestUri("scheduler://lease-reclaim");
            audit.setRequestParams("{\"instanceId\":" + instance.getId()
                    + ",\"cloudInstanceId\":\"" + instance.getCloudInstanceId()
                    + "\",\"leaseAction\":\"" + instance.getLeaseAction() + "\"}");
            audit.setStatus(status);
            audit.setResponseCode(responseCode);
            audit.setErrorMsg(errorMsg);
            audit.setClientIp("127.0.0.1");
            audit.setCostMs(costMs);
            audit.setCreatedAt(LocalDateTime.now());
            sysAuditLogMapper.insert(audit);
        } catch (Exception ex) {
            log.warn("Failed to insert {} audit log: {}", action, ex.getMessage());
        }
    }
}
