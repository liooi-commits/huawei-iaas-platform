package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.AlertRuleCreateRequest;
import com.biyelunwen.iaas.dto.AlertRuleUpdateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.MonitorAlertRule;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRuleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.CesMetricSupport.MetricDefinition;
import com.biyelunwen.iaas.vo.AlertRuleVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AlertRuleService {

    private final MonitorAlertRuleMapper monitorAlertRuleMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final SysUserMapper sysUserMapper;

    public PageResult<AlertRuleVO> listRules(long page, long size, Long ecsId, String metricName, Integer enabled) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<MonitorAlertRule> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(MonitorAlertRule::getUserId, currentUser.getUserId());
        }
        if (ecsId != null) {
            wrapper.eq(MonitorAlertRule::getEcsId, ecsId);
        }
        if (StringUtils.hasText(metricName)) {
            wrapper.eq(MonitorAlertRule::getMetricName, metricName.trim());
        }
        if (enabled != null) {
            wrapper.eq(MonitorAlertRule::getEnabled, enabled);
        }
        wrapper.orderByDesc(MonitorAlertRule::getCreatedAt, MonitorAlertRule::getId);

        Page<MonitorAlertRule> dbPage = monitorAlertRuleMapper.selectPage(new Page<>(page, size), wrapper);
        List<MonitorAlertRule> rules = dbPage.getRecords();
        Map<Long, String> ecsNames = resolveEcsNames(rules);
        Map<Long, String> usernames = resolveUsernames(rules);

        List<AlertRuleVO> records = rules.stream()
                .map(rule -> toVO(rule, ecsNames.get(rule.getEcsId()), usernames.get(rule.getUserId())))
                .toList();
        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public AlertRuleVO createRule(AlertRuleCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(request.getEcsId());
        if (ecs == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "目标云主机不存在");
        }
        if ("DELETED".equalsIgnoreCase(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "目标云主机已删除，无法创建告警规则");
        }
        if (!isAdmin && !ecs.getUserId().equals(currentUser.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权为其他用户的云主机创建告警规则");
        }

        MetricDefinition metricDef = CesMetricSupport.requireMetric(request.getMetricName());
        String dbOp = CesMetricSupport.toDbOperator(request.getComparisonOp());
        if (request.getThreshold() == null || request.getThreshold().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "告警阈值不能为负数");
        }
        String severity = CesMetricSupport.normalizeSeverity(request.getSeverity());
        int periodSeconds = request.getPeriodSeconds() != null && request.getPeriodSeconds() > 0
                ? request.getPeriodSeconds()
                : 300;
        int enabledFlag = !Boolean.FALSE.equals(request.getEnabled()) ? 1 : 0;

        LocalDateTime now = LocalDateTime.now();
        MonitorAlertRule rule = new MonitorAlertRule();
        rule.setUserId(currentUser.getUserId());
        rule.setRuleName(request.getName().trim());
        rule.setEcsId(ecs.getId());
        rule.setMetricName(metricDef.metricName());
        rule.setComparisonOperator(dbOp);
        rule.setThresholdValue(request.getThreshold());
        rule.setPeriodSeconds(periodSeconds);
        rule.setAlertLevel(severity);
        rule.setEnabled(enabledFlag);
        rule.setCreatedAt(now);
        rule.setUpdatedAt(now);
        monitorAlertRuleMapper.insert(rule);

        return toVO(rule, ecs.getInstanceName(), currentUser.getUsername());
    }

    public AlertRuleVO updateRule(Long id, AlertRuleUpdateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        MonitorAlertRule rule = requireRuleWithOwnership(id, currentUser);

        if (StringUtils.hasText(request.getName())) {
            rule.setRuleName(request.getName().trim());
        }
        if (StringUtils.hasText(request.getMetricName())) {
            MetricDefinition def = CesMetricSupport.requireMetric(request.getMetricName());
            rule.setMetricName(def.metricName());
        }
        if (StringUtils.hasText(request.getComparisonOp())) {
            rule.setComparisonOperator(CesMetricSupport.toDbOperator(request.getComparisonOp()));
        }
        if (request.getThreshold() != null) {
            if (request.getThreshold().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "告警阈值不能为负数");
            }
            rule.setThresholdValue(request.getThreshold());
        }
        if (StringUtils.hasText(request.getSeverity())) {
            rule.setAlertLevel(CesMetricSupport.normalizeSeverity(request.getSeverity()));
        }
        if (request.getPeriodSeconds() != null) {
            if (request.getPeriodSeconds() <= 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "评估周期必须为正整数");
            }
            rule.setPeriodSeconds(request.getPeriodSeconds());
        }
        if (request.getEnabled() != null) {
            rule.setEnabled(Boolean.TRUE.equals(request.getEnabled()) ? 1 : 0);
        }

        rule.setUpdatedAt(LocalDateTime.now());
        monitorAlertRuleMapper.updateById(rule);

        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(rule.getEcsId());
        SysUser owner = sysUserMapper.selectById(rule.getUserId());
        return toVO(
                rule,
                ecs == null ? null : ecs.getInstanceName(),
                owner == null ? null : owner.getUsername()
        );
    }

    public AlertRuleVO toggleRule(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        MonitorAlertRule rule = requireRuleWithOwnership(id, currentUser);
        rule.setEnabled(Integer.valueOf(1).equals(rule.getEnabled()) ? 0 : 1);
        rule.setUpdatedAt(LocalDateTime.now());
        monitorAlertRuleMapper.updateById(rule);

        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(rule.getEcsId());
        SysUser owner = sysUserMapper.selectById(rule.getUserId());
        return toVO(
                rule,
                ecs == null ? null : ecs.getInstanceName(),
                owner == null ? null : owner.getUsername()
        );
    }

    public void deleteRule(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        MonitorAlertRule rule = requireRuleWithOwnership(id, currentUser);
        monitorAlertRuleMapper.deleteById(rule.getId());
    }

    private MonitorAlertRule requireRuleWithOwnership(Long id, UserSession currentUser) {
        MonitorAlertRule rule = monitorAlertRuleMapper.selectById(id);
        if (rule == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "告警规则不存在");
        }
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        if (!isAdmin && !rule.getUserId().equals(currentUser.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的告警规则");
        }
        return rule;
    }

    private Map<Long, String> resolveEcsNames(List<MonitorAlertRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return Map.of();
        }
        Set<Long> ecsIds = rules.stream().map(MonitorAlertRule::getEcsId).collect(Collectors.toSet());
        if (ecsIds.isEmpty()) {
            return Map.of();
        }
        List<CloudEcsInstance> instances = cloudEcsInstanceMapper.selectBatchIds(ecsIds);
        return instances == null ? Map.of() : instances.stream()
                .collect(Collectors.toMap(CloudEcsInstance::getId, CloudEcsInstance::getInstanceName, (a, b) -> a));
    }

    private Map<Long, String> resolveUsernames(List<MonitorAlertRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return Map.of();
        }
        Set<Long> userIds = rules.stream().map(MonitorAlertRule::getUserId).collect(Collectors.toSet());
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = sysUserMapper.selectBatchIds(userIds);
        return users == null ? Map.of() : users.stream()
                .collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private AlertRuleVO toVO(MonitorAlertRule rule, String ecsName, String ownerUsername) {
        MetricDefinition def = CesMetricSupport.findMetric(rule.getMetricName());
        return AlertRuleVO.builder()
                .id(rule.getId())
                .userId(rule.getUserId())
                .ownerUsername(ownerUsername)
                .name(rule.getRuleName())
                .ecsId(rule.getEcsId())
                .ecsName(ecsName)
                .metricName(rule.getMetricName())
                .metricLabel(def == null ? rule.getMetricName() : def.label())
                .unit(def == null ? "" : def.unit())
                .comparisonOp(CesMetricSupport.toApiOperator(rule.getComparisonOperator()))
                .threshold(rule.getThresholdValue())
                .severity(CesMetricSupport.normalizeSeverity(rule.getAlertLevel()))
                .periodSeconds(rule.getPeriodSeconds())
                .enabled(Integer.valueOf(1).equals(rule.getEnabled()))
                .createdAt(rule.getCreatedAt())
                .updatedAt(rule.getUpdatedAt())
                .build();
    }
}
