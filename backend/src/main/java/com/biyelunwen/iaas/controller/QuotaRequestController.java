package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.QuotaRequestCreateDTO;
import com.biyelunwen.iaas.dto.QuotaRequestReviewDTO;
import com.biyelunwen.iaas.security.RequireRoles;
import com.biyelunwen.iaas.service.QuotaRequestService;
import com.biyelunwen.iaas.vo.QuotaRequestVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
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
@RequestMapping("/api/v1/quota-requests")
@RequiredArgsConstructor
public class QuotaRequestController {

    private final QuotaRequestService quotaRequestService;

    @PostMapping
    @AuditLog(module = "QUOTA", action = "SUBMIT_REQUEST")
    public Result<QuotaRequestVO> submitRequest(@Valid @RequestBody QuotaRequestCreateDTO request) {
        return Result.ok(quotaRequestService.submitRequest(request));
    }

    @GetMapping
    public Result<PageResult<QuotaRequestVO>> listRequests(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword) {
        return Result.ok(quotaRequestService.listRequests(page, size, status, keyword));
    }

    @GetMapping("/pending-count")
    public Result<Map<String, Long>> getPendingCount() {
        return Result.ok(Map.of("pendingCount", quotaRequestService.getPendingCount()));
    }

    @PutMapping("/{id}/approve")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "QUOTA", action = "APPROVE_REQUEST")
    public Result<QuotaRequestVO> approveRequest(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) QuotaRequestReviewDTO reviewDTO) {
        return Result.ok(quotaRequestService.approveRequest(id, reviewDTO));
    }

    @PutMapping("/{id}/reject")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "QUOTA", action = "REJECT_REQUEST")
    public Result<QuotaRequestVO> rejectRequest(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) QuotaRequestReviewDTO reviewDTO) {
        return Result.ok(quotaRequestService.rejectRequest(id, reviewDTO));
    }
}
