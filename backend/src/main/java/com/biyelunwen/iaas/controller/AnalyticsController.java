package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.CostEstimateRequest;
import com.biyelunwen.iaas.security.RequireRoles;
import com.biyelunwen.iaas.service.CloudPricingService;
import com.biyelunwen.iaas.service.CostAnalyticsService;
import com.biyelunwen.iaas.service.TopologyService;
import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import com.biyelunwen.iaas.vo.CostEstimateVO;
import com.biyelunwen.iaas.vo.CostOverviewVO;
import com.biyelunwen.iaas.vo.TopologyGraphVO;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/v1/analytics")
public class AnalyticsController {

    private final CostAnalyticsService costAnalyticsService;
    private final TopologyService topologyService;
    private final CloudPricingService cloudPricingService;

    @Autowired
    public AnalyticsController(CostAnalyticsService costAnalyticsService,
                               TopologyService topologyService,
                               @Nullable CloudPricingService cloudPricingService) {
        this.costAnalyticsService = costAnalyticsService;
        this.topologyService = topologyService;
        this.cloudPricingService = cloudPricingService;
    }

    @PostMapping("/cost-estimate")
    public Result<CostEstimateVO> estimateCost(@Valid @RequestBody CostEstimateRequest request) {
        return Result.ok(costAnalyticsService.estimateCost(request));
    }

    @GetMapping("/cost-overview")
    public Result<CostOverviewVO> getCostOverview() {
        return Result.ok(costAnalyticsService.getCostOverview());
    }

    @GetMapping("/topology")
    public Result<TopologyGraphVO> getTopology() {
        return Result.ok(topologyService.getTopology());
    }

    @GetMapping("/account-balance")
    @RequireRoles({"ADMIN"})
    public Result<CloudAccountBalanceVO> getAccountBalance() {
        if (cloudPricingService == null) {
            return Result.ok(CloudAccountBalanceVO.builder()
                    .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                    .availableAmount(null)
                    .currency(null)
                    .message("定价服务未初始化")
                    .fromCache(false)
                    .updatedAt(LocalDateTime.now())
                    .build());
        }
        return Result.ok(cloudPricingService.getAccountBalance());
    }
}
