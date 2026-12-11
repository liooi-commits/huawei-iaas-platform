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

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class AutoShutdownScheduler {

    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudEcsClient cloudEcsClient;
    private final EcsCacheService ecsCacheService;
    private final SysAuditLogMapper sysAuditLogMapper;
    private final IaasProperties iaasProperties;

    @Scheduled(cron = "${iaas.scheduler.auto-shutdown-cron:0 0/5 * * * ?}")
    public void runAutoShutdownCheck() {
        if (iaasProperties.getScheduler() != null && !iaasProperties.getScheduler().isAutoShutdownEnabled()) {
            return;
        }
        runAutoShutdownForHour(LocalDateTime.now().getHour());
    }

    public int runAutoShutdownForHour(int currentHour) {
        List<CloudEcsInstance> candidates = cloudEcsInstanceMapper.selectList(
                new LambdaQueryWrapper<CloudEcsInstance>()
                        .eq(CloudEcsInstance::getStatus, "RUNNING")
                        .eq(CloudEcsInstance::getAutoShutdownEnabled, 1)
                        .eq(CloudEcsInstance::getAutoShutdownHour, currentHour)
        );
        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }

        int stoppedCount = 0;
        for (CloudEcsInstance instance : candidates) {
            if (!"RUNNING".equals(instance.getStatus()) || !Integer.valueOf(1).equals(instance.getAutoShutdownEnabled())) {
                continue;
            }
            long startNs = System.nanoTime();
            String auditStatus = "SUCCESS";
            int responseCode = 200;
            String errorMsg = null;

            try {
                cloudEcsClient.stopInstance(instance.getCloudInstanceId());
                instance.setStatus("STOPPED");
                int prevSaved = instance.getSavedIdleHours() != null ? instance.getSavedIdleHours() : 0;
                instance.setSavedIdleHours(prevSaved + 8);
                instance.setUpdatedAt(LocalDateTime.now());
                cloudEcsInstanceMapper.updateById(instance);
                stoppedCount++;
            } catch (Exception ex) {
                auditStatus = "FAIL";
                responseCode = 502;
                errorMsg = ex.getMessage();
                log.warn("Auto-shutdown failed for instanceId={}: {}", instance.getId(), ex.getMessage());
            } finally {
                recordSystemAudit(instance, auditStatus, responseCode, errorMsg,
                        Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L));
            }
        }

        if (stoppedCount > 0) {
            ecsCacheService.evictAllEcsLists();
        }
        return stoppedCount;
    }

    private void recordSystemAudit(CloudEcsInstance instance,
                                   String status,
                                   int responseCode,
                                   String errorMsg,
                                   long costMs) {
        try {
            SysAuditLog audit = new SysAuditLog();
            audit.setUserId(instance.getUserId());
            audit.setUsername("system-scheduler");
            audit.setModule("ECS");
            audit.setAction("AUTO_SHUTDOWN");
            audit.setTargetType("ECS");
            audit.setTargetId(String.valueOf(instance.getId()));
            audit.setRequestMethod("SCHEDULER");
            audit.setRequestUri("scheduler://auto-shutdown");
            audit.setRequestParams("{\"instanceId\":" + instance.getId()
                    + ",\"cloudInstanceId\":\"" + instance.getCloudInstanceId()
                    + "\",\"autoShutdownHour\":" + instance.getAutoShutdownHour() + "}");
            audit.setStatus(status);
            audit.setResponseCode(responseCode);
            audit.setErrorMsg(errorMsg);
            audit.setClientIp("127.0.0.1");
            audit.setCostMs(costMs);
            audit.setCreatedAt(LocalDateTime.now());
            sysAuditLogMapper.insert(audit);
        } catch (Exception ex) {
            log.warn("Failed to insert AUTO_SHUTDOWN audit log: {}", ex.getMessage());
        }
    }
}
