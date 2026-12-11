package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.EcsAutoShutdownRequest;
import com.biyelunwen.iaas.dto.EcsBatchActionRequest;
import com.biyelunwen.iaas.dto.EcsChangeOsRequest;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.EcsDeletionProtectionRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRenewRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRequest;
import com.biyelunwen.iaas.dto.EcsRebootRequest;
import com.biyelunwen.iaas.dto.EcsReinstallOsRequest;
import com.biyelunwen.iaas.dto.EcsResetPasswordRequest;
import com.biyelunwen.iaas.dto.EcsResizeRequest;
import com.biyelunwen.iaas.dto.EcsTagsUpdateRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.EcsService;
import com.biyelunwen.iaas.vo.EcsBatchActionResultVO;
import com.biyelunwen.iaas.vo.EcsConnectGuideVO;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EcsOverviewVO;
import com.biyelunwen.iaas.vo.EcsRemoteConsoleVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorsVO;
import com.biyelunwen.iaas.vo.EcsSpecVO;
import com.biyelunwen.iaas.vo.EcsSyncStatusVO;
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

@RestController
@RequestMapping("/api/v1/ecs")
@RequiredArgsConstructor
public class EcsController {

    private final EcsService ecsService;

    @GetMapping("/specs")
    public Result<EcsSpecVO> specs(@RequestParam(defaultValue = "false") boolean forceRefresh) {
        return Result.ok(ecsService.getSpecs(forceRefresh));
    }

    @GetMapping
    @RequirePermissions({"ecs:view"})
    public Result<PageResult<EcsInstanceVO>> list(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long ownerUserId,
            @RequestParam(defaultValue = "false") boolean forceRefresh,
            @RequestParam(required = false) String tagKey,
            @RequestParam(required = false) String tagValue) {
        return Result.ok(ecsService.listInstances(page, size, keyword, status, ownerUserId, forceRefresh, tagKey, tagValue));
    }

    @GetMapping("/{id}")
    @RequirePermissions({"ecs:view"})
    public Result<EcsInstanceVO> detail(@PathVariable Long id) {
        return Result.ok(ecsService.getInstance(id));
    }

    @GetMapping("/{id}/overview")
    @RequirePermissions({"ecs:view"})
    public Result<EcsOverviewVO> overview(@PathVariable Long id) {
        return Result.ok(ecsService.getOverview(id));
    }

    @PostMapping
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "CREATE_ECS")
    public Result<EcsCreateResponseVO> create(@Valid @RequestBody EcsCreateRequest request) {
        return Result.ok(ecsService.createInstance(request));
    }

    @PostMapping("/batch-action")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "BATCH_ACTION")
    public Result<EcsBatchActionResultVO> batchAction(@Valid @RequestBody EcsBatchActionRequest request) {
        return Result.ok(ecsService.batchAction(request));
    }

    @PostMapping("/{id}/start")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "START_ECS")
    public Result<EcsInstanceVO> start(@PathVariable Long id) {
        return Result.ok(ecsService.startInstance(id));
    }

    @PostMapping("/{id}/stop")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "STOP_ECS")
    public Result<EcsInstanceVO> stop(@PathVariable Long id) {
        return Result.ok(ecsService.stopInstance(id));
    }

    @GetMapping("/{id}/resize-flavors")
    @RequirePermissions({"ecs:view"})
    public Result<EcsResizeFlavorsVO> resizeFlavors(@PathVariable Long id) {
        return Result.ok(ecsService.getResizeFlavors(id));
    }

    @PostMapping("/{id}/resize")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "RESIZE_ECS")
    public Result<EcsCreateResponseVO> resize(@PathVariable Long id,
                                              @Valid @RequestBody EcsResizeRequest request) {
        return Result.ok(ecsService.resizeInstance(id, request));
    }

    @PostMapping("/{id}/reboot")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "REBOOT_ECS")
    public Result<EcsCreateResponseVO> reboot(@PathVariable Long id,
                                              @RequestBody(required = false) EcsRebootRequest request) {
        return Result.ok(ecsService.rebootInstance(id, request));
    }

    @PostMapping("/{id}/reinstall-os")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "REINSTALL_ECS_OS")
    public Result<EcsCreateResponseVO> reinstallOs(@PathVariable Long id,
                                                   @Valid @RequestBody(required = false) EcsReinstallOsRequest request) {
        return Result.ok(ecsService.reinstallOs(id, request));
    }

    @PostMapping("/{id}/change-os")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "CHANGE_ECS_OS")
    public Result<EcsCreateResponseVO> changeOs(@PathVariable Long id,
                                                @Valid @RequestBody EcsChangeOsRequest request) {
        return Result.ok(ecsService.changeOs(id, request));
    }

    @PostMapping("/{id}/sync-status")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "SYNC_STATUS")
    public Result<EcsSyncStatusVO> syncStatus(@PathVariable Long id) {
        return Result.ok(ecsService.syncInstanceStatus(id));
    }

    @PostMapping("/{id}/reset-password")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "RESET_ECS_PASSWORD")
    public Result<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody EcsResetPasswordRequest request) {
        ecsService.resetPassword(id, request);
        return Result.ok();
    }

    @PutMapping("/{id}/auto-shutdown")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "UPDATE_AUTO_SHUTDOWN")
    public Result<EcsInstanceVO> updateAutoShutdown(@PathVariable Long id, @Valid @RequestBody EcsAutoShutdownRequest request) {
        return Result.ok(ecsService.updateAutoShutdown(id, request));
    }

    @PutMapping("/{id}/lease")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "UPDATE_LEASE")
    public Result<EcsInstanceVO> updateLease(@PathVariable Long id, @Valid @RequestBody EcsLeaseRequest request) {
        return Result.ok(ecsService.updateLease(id, request));
    }

    @PostMapping("/{id}/lease/renew")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "RENEW_LEASE")
    public Result<EcsInstanceVO> renewLease(@PathVariable Long id, @Valid @RequestBody EcsLeaseRenewRequest request) {
        return Result.ok(ecsService.renewLease(id, request));
    }

    @PutMapping("/{id}/tags")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "UPDATE_TAGS")
    public Result<EcsInstanceVO> updateTags(@PathVariable Long id, @RequestBody EcsTagsUpdateRequest request) {
        return Result.ok(ecsService.updateTags(id, request));
    }

    @PutMapping("/{id}/deletion-protection")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "UPDATE_DELETION_PROTECTION")
    public Result<EcsInstanceVO> updateDeletionProtection(@PathVariable Long id,
                                                          @Valid @RequestBody EcsDeletionProtectionRequest request) {
        return Result.ok(ecsService.updateDeletionProtection(id, request));
    }

    @GetMapping("/{id}/connect-guide")
    @RequirePermissions({"ecs:view"})
    public Result<EcsConnectGuideVO> connectGuide(@PathVariable Long id) {
        return Result.ok(ecsService.getConnectGuide(id));
    }

    @PostMapping("/{id}/remote-console")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "OPEN_REMOTE_CONSOLE")
    public Result<EcsRemoteConsoleVO> remoteConsole(@PathVariable Long id) {
        return Result.ok(ecsService.getRemoteConsole(id));
    }

    @DeleteMapping("/{id}")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "ECS", action = "DELETE_ECS")
    public Result<EcsCreateResponseVO> delete(@PathVariable Long id) {
        return Result.ok(ecsService.deleteInstance(id));
    }
}
