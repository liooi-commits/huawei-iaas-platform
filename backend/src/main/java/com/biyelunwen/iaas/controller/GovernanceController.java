package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.service.GovernanceService;
import com.biyelunwen.iaas.vo.FinOpsWasteScanVO;
import com.biyelunwen.iaas.vo.SecurityComplianceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for SecOps compliance inspection and FinOps idle waste governance.
 */
@RestController
@RequestMapping("/api/v1/governance")
@RequiredArgsConstructor
public class GovernanceController {

    private final GovernanceService governanceService;

    @GetMapping("/security-check")
    public Result<SecurityComplianceVO> securityCheck(@RequestParam(required = false) Long userId) {
        return Result.ok(governanceService.securityCheck(userId));
    }

    @GetMapping("/waste-scan")
    public Result<FinOpsWasteScanVO> wasteScan(
            @RequestParam(required = false) Long userId,
            @RequestParam(defaultValue = "7") int idleDays,
            @RequestParam(defaultValue = "30") int snapshotIdleDays) {
        return Result.ok(governanceService.wasteScan(userId, idleDays, snapshotIdleDays));
    }
}
