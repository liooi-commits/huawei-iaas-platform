package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.CloudCesClient.CesQueryContext;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.entity.MonitorAlertRule;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRuleMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.CesMetricSupport.MetricDefinition;
import com.biyelunwen.iaas.vo.AlertEvaluateResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class AlertEvaluationService {

    private final MonitorAlertRuleMapper monitorAlertRuleMapper;
    private final MonitorAlertRecordMapper monitorAlertRecordMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudCesClient cloudCesClient;
    private final IaasProperties iaasProperties;
    private final MockLoadProfileService mockLoadProfileService;

    public AlertEvaluationService(MonitorAlertRuleMapper monitorAlertRuleMapper,
                                  MonitorAlertRecordMapper monitorAlertRecordMapper,
                                  CloudEcsInstanceMapper cloudEcsInstanceMapper,
                                  CloudCesClient cloudCesClient,
                                  IaasProperties iaasProperties) {
        this(
                monitorAlertRuleMapper,
                monitorAlertRecordMapper,
                cloudEcsInstanceMapper,
                cloudCesClient,
                iaasProperties,
                null
        );
    }

    @Autowired
    public AlertEvaluationService(MonitorAlertRuleMapper monitorAlertRuleMapper,
                                  MonitorAlertRecordMapper monitorAlertRecordMapper,
                                  CloudEcsInstanceMapper cloudEcsInstanceMapper,
                                  CloudCesClient cloudCesClient,
                                  IaasProperties iaasProperties,
                                  MockLoadProfileService mockLoadProfileService) {
        this.monitorAlertRuleMapper = monitorAlertRuleMapper;
        this.monitorAlertRecordMapper = monitorAlertRecordMapper;
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.cloudCesClient = cloudCesClient;
        this.iaasProperties = iaasProperties;
        this.mockLoadProfileService = mockLoadProfileService;
    }

    public AlertEvaluateResultVO evaluateForCurrentUser() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<MonitorAlertRule> wrapper = new LambdaQueryWrapper<MonitorAlertRule>()
                .eq(MonitorAlertRule::getEnabled, 1);
        if (!isAdmin) {
            wrapper.eq(MonitorAlertRule::getUserId, currentUser.getUserId());
        }
        List<MonitorAlertRule> rules = monitorAlertRuleMapper.selectList(wrapper);
        return evaluateRules(rules);
    }

    public AlertEvaluateResultVO evaluateAllEnabledRules() {
        List<MonitorAlertRule> rules = monitorAlertRuleMapper.selectList(
                new LambdaQueryWrapper<MonitorAlertRule>().eq(MonitorAlertRule::getEnabled, 1)
        );
        return evaluateRules(rules);
    }

    AlertEvaluateResultVO evaluateRules(List<MonitorAlertRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return new AlertEvaluateResultVO(0, 0);
        }

        Set<Long> ecsIds = rules.stream()
                .map(MonitorAlertRule::getEcsId)
                .collect(Collectors.toSet());
        List<CloudEcsInstance> instances = ecsIds.isEmpty()
                ? List.of()
                : cloudEcsInstanceMapper.selectBatchIds(ecsIds);
        Map<Long, CloudEcsInstance> ecsMap = instances == null
                ? Map.of()
                : instances.stream().collect(Collectors.toMap(CloudEcsInstance::getId, e -> e, (a, b) -> a));

        Map<String, Double> metricCache = new HashMap<>();
        long cooldownSeconds = iaasProperties.getScheduler() != null
                ? iaasProperties.getScheduler().getAlertCooldownSeconds()
                : 300L;

        int evaluated = 0;
        int triggered = 0;

        for (MonitorAlertRule rule : rules) {
            if (!Integer.valueOf(1).equals(rule.getEnabled())) {
                continue;
            }
            CloudEcsInstance ecs = ecsMap.get(rule.getEcsId());
            if (ecs == null || !"RUNNING".equalsIgnoreCase(ecs.getStatus())) {
                continue;
            }

            evaluated++;
            String cacheKey = ecs.getCloudInstanceId() + "::" + rule.getMetricName();
            Double latest;
            try {
                if (metricCache.containsKey(cacheKey)) {
                    latest = metricCache.get(cacheKey);
                } else {
                    String activeProfile = mockLoadProfileService != null
                            ? mockLoadProfileService.getProfile(ecs.getId())
                            : "NORMAL";
                    if (ecs.getCreatedAt() == null
                            && ecs.getLastStartedAt() == null
                            && "NORMAL".equalsIgnoreCase(activeProfile)) {
                        latest = cloudCesClient.queryLatestMetric(
                                ecs.getCloudInstanceId(),
                                ecs.getInstanceName(),
                                rule.getMetricName()
                        );
                    } else {
                        latest = cloudCesClient.queryLatestMetric(
                                ecs.getCloudInstanceId(),
                                ecs.getInstanceName(),
                                rule.getMetricName(),
                                new CesQueryContext(ecs.getCreatedAt(), ecs.getLastStartedAt(), ecs.getStatus(), activeProfile)
                        );
                    }
                    metricCache.put(cacheKey, latest);
                }
            } catch (Exception ex) {
                log.warn("Alert evaluation skipped for ruleId={}, ecsId={}: {}",
                        rule.getId(), ecs.getId(), ex.getMessage());
                continue;
            }

            if (latest == null) {
                continue;
            }

            BigDecimal observed = BigDecimal.valueOf(latest).setScale(2, RoundingMode.HALF_UP);
            if (!CesMetricSupport.isBreached(observed, rule.getComparisonOperator(), rule.getThresholdValue())) {
                continue;
            }

            if (isInCooldown(rule.getId(), cooldownSeconds)) {
                continue;
            }

            MonitorAlertRecord record = buildAlertRecord(rule, ecs, observed);
            monitorAlertRecordMapper.insert(record);
            triggered++;
        }

        return new AlertEvaluateResultVO(evaluated, triggered);
    }

    private boolean isInCooldown(Long ruleId, long cooldownSeconds) {
        if (cooldownSeconds <= 0) {
            return false;
        }
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(cooldownSeconds);
        Long recentUnreadCount = monitorAlertRecordMapper.selectCount(
                new LambdaQueryWrapper<MonitorAlertRecord>()
                        .eq(MonitorAlertRecord::getRuleId, ruleId)
                        .eq(MonitorAlertRecord::getIsRead, 0)
                        .ge(MonitorAlertRecord::getTriggeredAt, cutoff)
        );
        return recentUnreadCount != null && recentUnreadCount > 0;
    }

    private MonitorAlertRecord buildAlertRecord(MonitorAlertRule rule, CloudEcsInstance ecs, BigDecimal observed) {
        MetricDefinition def = CesMetricSupport.findMetric(rule.getMetricName());
        String metricLabel = def == null ? rule.getMetricName() : def.label();
        String unit = def == null ? "" : def.unit();
        String op = CesMetricSupport.toDbOperator(rule.getComparisonOperator());
        String level = CesMetricSupport.normalizeSeverity(rule.getAlertLevel());

        String message = String.format("云主机 [%s] %s 当前值 %s%s，满足规则 [%s] 条件 (%s %s%s)",
                ecs.getInstanceName(),
                metricLabel,
                observed.toPlainString(),
                unit,
                rule.getRuleName(),
                op,
                rule.getThresholdValue().toPlainString(),
                unit);

        MonitorAlertRecord record = new MonitorAlertRecord();
        record.setRuleId(rule.getId());
        record.setUserId(rule.getUserId());
        record.setEcsId(ecs.getId());
        record.setMetricName(rule.getMetricName());
        record.setCurrentValue(observed);
        record.setThresholdValue(rule.getThresholdValue());
        record.setAlertLevel(level);
        record.setMessage(message);
        record.setIsRead(0);
        record.setHandleStatus("OPEN");
        record.setTriggeredAt(LocalDateTime.now());
        return record;
    }
}
