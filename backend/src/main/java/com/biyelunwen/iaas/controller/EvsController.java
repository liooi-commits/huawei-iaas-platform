package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.EvsAttachRequest;
import com.biyelunwen.iaas.dto.EvsCreateRequest;
import com.biyelunwen.iaas.dto.EvsResizeRequest;
import com.biyelunwen.iaas.dto.EvsSnapshotCreateRequest;
import com.biyelunwen.iaas.dto.EvsSnapshotPolicyToggleRequest;
import com.biyelunwen.iaas.dto.EvsSnapshotPolicyUpsertRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.EvsService;
import com.biyelunwen.iaas.service.EvsSnapshotPolicyService;
import com.biyelunwen.iaas.vo.EvsResizeResponseVO;
import com.biyelunwen.iaas.vo.EvsSnapshotPolicyVO;
import com.biyelunwen.iaas.vo.EvsSnapshotVO;
import com.biyelunwen.iaas.vo.EvsVolumeVO;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/evs")
@RequirePermissions({"evs:manage"})
public class EvsController {

    private final EvsService evsService;
    private final EvsSnapshotPolicyService evsSnapshotPolicyService;

    @Autowired
    public EvsController(EvsService evsService,
                         @Nullable EvsSnapshotPolicyService evsSnapshotPolicyService) {
        this.evsService = evsService;
        this.evsSnapshotPolicyService = evsSnapshotPolicyService;
    }

    @GetMapping
    public Result<PageResult<EvsVolumeVO>> list(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long ownerUserId) {
        return Result.ok(evsService.listVolumes(page, size, keyword, status, ownerUserId));
    }

    @PostMapping
    @AuditLog(module = "EVS", action = "CREATE_VOLUME")
    public Result<EvsVolumeVO> create(@Valid @RequestBody EvsCreateRequest request) {
        return Result.ok(evsService.createVolume(request));
    }

    @PostMapping("/{id}/attach")
    @AuditLog(module = "EVS", action = "ATTACH_VOLUME")
    public Result<EvsVolumeVO> attach(@PathVariable Long id, @Valid @RequestBody EvsAttachRequest request) {
        return Result.ok(evsService.attachVolume(id, request));
    }

    @PostMapping("/{id}/detach")
    @AuditLog(module = "EVS", action = "DETACH_VOLUME")
    public Result<EvsVolumeVO> detach(@PathVariable Long id) {
        return Result.ok(evsService.detachVolume(id));
    }

    @DeleteMapping("/{id}")
    @AuditLog(module = "EVS", action = "DELETE_VOLUME")
    public Result<Void> delete(@PathVariable Long id) {
        evsService.deleteVolume(id);
        return Result.ok();
    }

    @PostMapping("/{id}/resize")
    @AuditLog(module = "EVS", action = "RESIZE_EVS")
    public Result<EvsResizeResponseVO> resize(@PathVariable Long id,
                                              @Valid @RequestBody EvsResizeRequest request) {
        return Result.ok(evsService.resizeVolume(id, request));
    }

    @GetMapping("/snapshots")
    public Result<List<EvsSnapshotVO>> listSnapshots(@RequestParam(required = false) Long volumeId) {
        return Result.ok(evsService.listSnapshots(volumeId));
    }

    @PostMapping("/{volumeId}/snapshots")
    @AuditLog(module = "EVS", action = "CREATE_EVS_SNAPSHOT")
    public Result<EvsSnapshotVO> createSnapshot(@PathVariable Long volumeId,
                                                @Valid @RequestBody EvsSnapshotCreateRequest request) {
        return Result.ok(evsService.createSnapshot(volumeId, request));
    }

    @PostMapping("/snapshots/{snapshotId}/rollback")
    @AuditLog(module = "EVS", action = "ROLLBACK_EVS_SNAPSHOT")
    public Result<EvsSnapshotVO> rollbackSnapshot(@PathVariable Long snapshotId) {
        return Result.ok(evsService.rollbackSnapshot(snapshotId));
    }

    @DeleteMapping("/snapshots/{snapshotId}")
    @AuditLog(module = "EVS", action = "DELETE_EVS_SNAPSHOT")
    public Result<Void> deleteSnapshot(@PathVariable Long snapshotId) {
        evsService.deleteSnapshot(snapshotId);
        return Result.ok();
    }

    @GetMapping("/snapshot-policies")
    public Result<List<EvsSnapshotPolicyVO>> listSnapshotPolicies() {
        return Result.ok(requirePolicyService().listPolicies());
    }

    @PostMapping("/{volumeId}/snapshot-policy")
    @AuditLog(module = "EVS", action = "UPSERT_SNAPSHOT_POLICY")
    public Result<EvsSnapshotPolicyVO> upsertSnapshotPolicy(
            @PathVariable Long volumeId,
            @Valid @RequestBody EvsSnapshotPolicyUpsertRequest request) {
        return Result.ok(requirePolicyService().upsertPolicy(volumeId, request));
    }

    @PutMapping("/snapshot-policies/{policyId}/toggle")
    @AuditLog(module = "EVS", action = "TOGGLE_SNAPSHOT_POLICY")
    public Result<EvsSnapshotPolicyVO> toggleSnapshotPolicy(
            @PathVariable Long policyId,
            @Valid @RequestBody EvsSnapshotPolicyToggleRequest request) {
        return Result.ok(requirePolicyService().togglePolicy(policyId, Boolean.TRUE.equals(request.getEnabled())));
    }

    @DeleteMapping("/snapshot-policies/{policyId}")
    @AuditLog(module = "EVS", action = "DELETE_SNAPSHOT_POLICY")
    public Result<Void> deleteSnapshotPolicy(@PathVariable Long policyId) {
        requirePolicyService().deletePolicy(policyId);
        return Result.ok();
    }

    @PostMapping("/snapshot-policies/{policyId}/run-now")
    @AuditLog(module = "EVS", action = "RUN_SNAPSHOT_POLICY")
    public Result<EvsSnapshotPolicyVO> runSnapshotPolicyNow(@PathVariable Long policyId) {
        return Result.ok(requirePolicyService().runPolicyNow(policyId));
    }

    private EvsSnapshotPolicyService requirePolicyService() {
        if (evsSnapshotPolicyService == null) {
            throw new IllegalStateException("EvsSnapshotPolicyService is not configured");
        }
        return evsSnapshotPolicyService;
    }
}
