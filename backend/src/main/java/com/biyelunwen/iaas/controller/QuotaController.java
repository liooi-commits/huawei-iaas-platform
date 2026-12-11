package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.QuotaUpdateRequest;
import com.biyelunwen.iaas.security.RequireRoles;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.QuotaService;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/quotas")
@RequiredArgsConstructor
public class QuotaController {

    private final QuotaService quotaService;

    @GetMapping("/me")
    public Result<QuotaUsageVO> myQuota() {
        UserSession current = UserContextHolder.requireCurrentUser();
        return Result.ok(quotaService.getQuotaUsage(current.getUserId(), current.getUsername(), current.getNickname()));
    }

    @GetMapping
    @RequireRoles({"ADMIN"})
    public Result<PageResult<QuotaUsageVO>> listQuotas(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String keyword) {
        return Result.ok(quotaService.listQuotas(pageNum, pageSize, keyword));
    }

    @PutMapping("/{userId}")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "QUOTA", action = "UPDATE_QUOTA")
    public Result<QuotaUsageVO> updateQuota(@PathVariable Long userId, @Valid @RequestBody QuotaUpdateRequest request) {
        return Result.ok(quotaService.updateQuota(userId, request));
    }
}
