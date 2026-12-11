package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.AlertHandleRequest;
import com.biyelunwen.iaas.dto.AlertRuleCreateRequest;
import com.biyelunwen.iaas.dto.AlertRuleUpdateRequest;
import com.biyelunwen.iaas.dto.MockLoadInjectRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.AlertEvaluationService;
import com.biyelunwen.iaas.service.AlertRecordService;
import com.biyelunwen.iaas.service.AlertRuleService;
import com.biyelunwen.iaas.service.CesMonitorService;
import com.biyelunwen.iaas.vo.AlertEvaluateResultVO;
import com.biyelunwen.iaas.vo.AlertRecordVO;
import com.biyelunwen.iaas.vo.AlertRuleVO;
import com.biyelunwen.iaas.vo.EcsMetricsVO;
import com.biyelunwen.iaas.vo.MockLoadProfileVO;
import com.biyelunwen.iaas.vo.UnreadAlertCountVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/monitor")
@RequirePermissions({"monitor:manage"})
@RequiredArgsConstructor
public class MonitorController {

    private final CesMonitorService cesMonitorService;
    private final AlertRuleService alertRuleService;
    private final AlertEvaluationService alertEvaluationService;
    private final AlertRecordService alertRecordService;

    // ==================== CES Metrics ====================

    @GetMapping("/ecs/{ecsId}/metrics")
    public Result<EcsMetricsVO> getEcsMetrics(
            @PathVariable Long ecsId,
            @RequestParam(defaultValue = "1h") String range,
            @RequestParam(defaultValue = "false") boolean forceRefresh) {
        return Result.ok(cesMonitorService.getEcsMetrics(ecsId, range, forceRefresh));
    }

    @GetMapping("/ecs/{ecsId}/mock-load")
    public Result<MockLoadProfileVO> getMockLoadProfile(@PathVariable Long ecsId) {
        return Result.ok(cesMonitorService.getMockLoadProfile(ecsId));
    }

    @PostMapping("/ecs/{ecsId}/mock-load")
    @AuditLog(module = "MONITOR", action = "MOCK_LOAD_INJECT")
    public Result<MockLoadProfileVO> injectMockLoadProfile(
            @PathVariable Long ecsId,
            @Valid @RequestBody MockLoadInjectRequest request) {
        return Result.ok(cesMonitorService.injectMockLoadProfile(ecsId, request.getProfile()));
    }

    // ==================== Alert Rules ====================

    @GetMapping("/alert-rules")
    public Result<PageResult<AlertRuleVO>> listAlertRules(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Long ecsId,
            @RequestParam(required = false) String metricName,
            @RequestParam(required = false) Integer enabled) {
        return Result.ok(alertRuleService.listRules(page, size, ecsId, metricName, enabled));
    }

    @PostMapping("/alert-rules")
    @AuditLog(module = "MONITOR", action = "CREATE_ALERT_RULE")
    public Result<AlertRuleVO> createAlertRule(@Valid @RequestBody AlertRuleCreateRequest request) {
        return Result.ok(alertRuleService.createRule(request));
    }

    @PutMapping("/alert-rules/{id}")
    @AuditLog(module = "MONITOR", action = "UPDATE_ALERT_RULE")
    public Result<AlertRuleVO> updateAlertRule(
            @PathVariable Long id,
            @Valid @RequestBody AlertRuleUpdateRequest request) {
        return Result.ok(alertRuleService.updateRule(id, request));
    }

    @PutMapping("/alert-rules/{id}/toggle")
    @AuditLog(module = "MONITOR", action = "TOGGLE_ALERT_RULE")
    public Result<AlertRuleVO> toggleAlertRule(@PathVariable Long id) {
        return Result.ok(alertRuleService.toggleRule(id));
    }

    @DeleteMapping("/alert-rules/{id}")
    @AuditLog(module = "MONITOR", action = "DELETE_ALERT_RULE")
    public Result<Void> deleteAlertRule(@PathVariable Long id) {
        alertRuleService.deleteRule(id);
        return Result.ok();
    }

    @PostMapping("/alert-rules/evaluate")
    @AuditLog(module = "MONITOR", action = "EVALUATE_ALERT_RULES")
    public Result<AlertEvaluateResultVO> evaluateAlertRules() {
        return Result.ok(alertEvaluationService.evaluateForCurrentUser());
    }

    // ==================== In-App Alert Records ====================

    @GetMapping("/alerts")
    public Result<PageResult<AlertRecordVO>> listAlerts(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Integer isRead,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) Long ecsId,
            @RequestParam(required = false) String handleStatus) {
        return Result.ok(alertRecordService.listAlerts(page, size, isRead, status, severity, ecsId, handleStatus));
    }

    @GetMapping("/alerts/unread-count")
    public Result<UnreadAlertCountVO> getUnreadAlertCount() {
        return Result.ok(alertRecordService.getUnreadCount());
    }

    @PutMapping("/alerts/{id}/read")
    @AuditLog(module = "MONITOR", action = "READ_ALERT")
    public Result<Void> markAlertAsRead(@PathVariable Long id) {
        alertRecordService.markAsRead(id);
        return Result.ok();
    }

    @PutMapping("/alerts/{id}/handle")
    @AuditLog(module = "MONITOR", action = "HANDLE_ALERT")
    public Result<AlertRecordVO> handleAlert(
            @PathVariable Long id,
            @Valid @RequestBody AlertHandleRequest request) {
        return Result.ok(alertRecordService.handleAlert(id, request));
    }

    @PutMapping("/alerts/read-all")
    @AuditLog(module = "MONITOR", action = "READ_ALL_ALERTS")
    public Result<Map<String, Integer>> markAllAlertsAsRead() {
        int updated = alertRecordService.markAllAsRead();
        return Result.ok(Map.of("updatedCount", updated));
    }
}
