package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.AlertHandleRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.entity.MonitorAlertRule;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRuleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.CesMetricSupport.MetricDefinition;
import com.biyelunwen.iaas.vo.AlertRecordVO;
import com.biyelunwen.iaas.vo.UnreadAlertCountVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AlertRecordService {

    private static final Set<String> VALID_HANDLE_STATUSES = Set.of("OPEN", "ACKNOWLEDGED", "RESOLVED");

    private final MonitorAlertRecordMapper monitorAlertRecordMapper;
    private final MonitorAlertRuleMapper monitorAlertRuleMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final SysUserMapper sysUserMapper;

    public PageResult<AlertRecordVO> listAlerts(long page,
                                                long size,
                                                Integer isRead,
                                                String status,
                                                String severity,
                                                Long ecsId) {
        return listAlerts(page, size, isRead, status, severity, ecsId, null);
    }

    public PageResult<AlertRecordVO> listAlerts(long page,
                                                long size,
                                                Integer isRead,
                                                String status,
                                                String severity,
                                                Long ecsId,
                                                String handleStatus) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<MonitorAlertRecord> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(MonitorAlertRecord::getUserId, currentUser.getUserId());
        }
        Integer resolvedIsRead = resolveReadFilter(isRead, status);
        if (resolvedIsRead != null) {
            wrapper.eq(MonitorAlertRecord::getIsRead, resolvedIsRead);
        }
        if (StringUtils.hasText(severity)) {
            wrapper.eq(MonitorAlertRecord::getAlertLevel, CesMetricSupport.normalizeSeverity(severity));
        }
        if (ecsId != null) {
            wrapper.eq(MonitorAlertRecord::getEcsId, ecsId);
        }
        if (StringUtils.hasText(handleStatus)) {
            wrapper.eq(MonitorAlertRecord::getHandleStatus, normalizeHandleStatus(handleStatus));
        }
        wrapper.orderByDesc(MonitorAlertRecord::getTriggeredAt, MonitorAlertRecord::getId);

        Page<MonitorAlertRecord> dbPage = monitorAlertRecordMapper.selectPage(new Page<>(page, size), wrapper);
        List<MonitorAlertRecord> records = dbPage.getRecords();

        Map<Long, String> ruleNames = resolveRuleNames(records);
        Map<Long, String> ecsNames = resolveEcsNames(records);
        Map<Long, String> usernames = resolveUsernames(records);

        List<AlertRecordVO> vos = records.stream()
                .map(rec -> toVO(rec, ruleNames.get(rec.getRuleId()), ecsNames.get(rec.getEcsId()),
                        usernames.get(rec.getUserId())))
                .toList();
        return new PageResult<>(vos, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public UnreadAlertCountVO getUnreadCount() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<MonitorAlertRecord> wrapper = new LambdaQueryWrapper<MonitorAlertRecord>()
                .eq(MonitorAlertRecord::getIsRead, 0);
        if (!isAdmin) {
            wrapper.eq(MonitorAlertRecord::getUserId, currentUser.getUserId());
        }
        Long count = monitorAlertRecordMapper.selectCount(wrapper);
        return new UnreadAlertCountVO(count == null ? 0L : count);
    }

    public void markAsRead(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        MonitorAlertRecord record = monitorAlertRecordMapper.selectById(id);
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "告警记录不存在");
        }
        if (!isAdmin && !record.getUserId().equals(currentUser.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的告警记录");
        }
        if (!Integer.valueOf(1).equals(record.getIsRead())) {
            record.setIsRead(1);
            monitorAlertRecordMapper.updateById(record);
        }
    }

    public int markAllAsRead() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<MonitorAlertRecord> wrapper = new LambdaQueryWrapper<MonitorAlertRecord>()
                .eq(MonitorAlertRecord::getIsRead, 0);
        if (!isAdmin) {
            wrapper.eq(MonitorAlertRecord::getUserId, currentUser.getUserId());
        }
        MonitorAlertRecord updateEntity = new MonitorAlertRecord();
        updateEntity.setIsRead(1);
        return monitorAlertRecordMapper.update(updateEntity, wrapper);
    }

    public AlertRecordVO handleAlert(Long id, AlertHandleRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        MonitorAlertRecord record = monitorAlertRecordMapper.selectById(id);
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "告警记录不存在");
        }
        if (!isAdmin) {
            boolean ownsAlert = currentUser.getUserId().equals(record.getUserId());
            if (!ownsAlert) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权处置其他用户的告警记录");
            }
            if (record.getEcsId() != null) {
                CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(record.getEcsId());
                if (ecs != null && !currentUser.getUserId().equals(ecs.getUserId())) {
                    throw new BusinessException(ErrorCode.FORBIDDEN, "无权处置其他用户云主机的告警记录");
                }
            }
        }

        String nextStatus = normalizeHandleStatus(request.getHandleStatus());
        record.setHandleStatus(nextStatus);
        record.setHandledBy(currentUser.getUsername());
        record.setHandleNote(StringUtils.hasText(request.getHandleNote()) ? request.getHandleNote().trim() : null);
        record.setHandledAt(LocalDateTime.now());
        monitorAlertRecordMapper.updateById(record);

        Map<Long, String> ruleNames = resolveRuleNames(List.of(record));
        Map<Long, String> ecsNames = resolveEcsNames(List.of(record));
        Map<Long, String> usernames = resolveUsernames(List.of(record));
        return toVO(
                record,
                ruleNames.get(record.getRuleId()),
                ecsNames.get(record.getEcsId()),
                usernames.get(record.getUserId())
        );
    }

    private String normalizeHandleStatus(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_HANDLE_STATUSES.contains(normalized)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的告警处置状态: " + raw + "，仅支持 OPEN | ACKNOWLEDGED | RESOLVED");
        }
        return normalized;
    }

    private Integer resolveReadFilter(Integer isRead, String status) {
        if (isRead != null) {
            if (isRead != 0 && isRead != 1) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "isRead 参数仅支持 0 或 1");
            }
            return isRead;
        }
        if (!StringUtils.hasText(status)) {
            return null;
        }
        return switch (status.trim().toUpperCase()) {
            case "UNREAD", "0" -> 0;
            case "READ", "1" -> 1;
            default -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的告警状态过滤值: " + status + "，仅支持 UNREAD 或 READ");
        };
    }

    private Map<Long, String> resolveRuleNames(List<MonitorAlertRecord> records) {
        if (records == null || records.isEmpty()) {
            return Map.of();
        }
        Set<Long> ruleIds = records.stream().map(MonitorAlertRecord::getRuleId).collect(Collectors.toSet());
        if (ruleIds.isEmpty()) {
            return Map.of();
        }
        List<MonitorAlertRule> rules = monitorAlertRuleMapper.selectBatchIds(ruleIds);
        return rules == null ? Map.of() : rules.stream()
                .collect(Collectors.toMap(MonitorAlertRule::getId, MonitorAlertRule::getRuleName, (a, b) -> a));
    }

    private Map<Long, String> resolveEcsNames(List<MonitorAlertRecord> records) {
        if (records == null || records.isEmpty()) {
            return Map.of();
        }
        Set<Long> ecsIds = records.stream().map(MonitorAlertRecord::getEcsId).collect(Collectors.toSet());
        if (ecsIds.isEmpty()) {
            return Map.of();
        }
        List<CloudEcsInstance> instances = cloudEcsInstanceMapper.selectBatchIds(ecsIds);
        return instances == null ? Map.of() : instances.stream()
                .collect(Collectors.toMap(CloudEcsInstance::getId, CloudEcsInstance::getInstanceName, (a, b) -> a));
    }

    private Map<Long, String> resolveUsernames(List<MonitorAlertRecord> records) {
        if (records == null || records.isEmpty()) {
            return Map.of();
        }
        Set<Long> userIds = records.stream().map(MonitorAlertRecord::getUserId).collect(Collectors.toSet());
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = sysUserMapper.selectBatchIds(userIds);
        return users == null ? Map.of() : users.stream()
                .collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private AlertRecordVO toVO(MonitorAlertRecord rec, String ruleName, String ecsName, String ownerUsername) {
        MetricDefinition def = CesMetricSupport.findMetric(rec.getMetricName());
        return AlertRecordVO.builder()
                .id(rec.getId())
                .ruleId(rec.getRuleId())
                .ruleName(ruleName)
                .userId(rec.getUserId())
                .ownerUsername(ownerUsername)
                .ecsId(rec.getEcsId())
                .ecsName(ecsName)
                .metricName(rec.getMetricName())
                .metricLabel(def == null ? rec.getMetricName() : def.label())
                .unit(def == null ? "" : def.unit())
                .currentValue(rec.getCurrentValue())
                .thresholdValue(rec.getThresholdValue())
                .severity(CesMetricSupport.normalizeSeverity(rec.getAlertLevel()))
                .message(rec.getMessage())
                .isRead(Integer.valueOf(1).equals(rec.getIsRead()))
                .handleStatus(StringUtils.hasText(rec.getHandleStatus()) ? rec.getHandleStatus() : "OPEN")
                .handledBy(rec.getHandledBy())
                .handleNote(rec.getHandleNote())
                .handledAt(rec.getHandledAt())
                .triggeredAt(rec.getTriggeredAt())
                .build();
    }
}
