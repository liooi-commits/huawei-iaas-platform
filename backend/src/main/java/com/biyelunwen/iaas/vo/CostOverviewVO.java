package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CostOverviewVO {

    private int runningEcsCount;
    private int stoppedEcsCount;
    private int autoShutdownProtectedCount;
    private int leaseProtectedCount;
    private double computeHourlyCost;
    private double storageHourlyCost;
    private double networkHourlyCost;
    private double currentHourlyCost;
    private double estimatedDailyCost;
    private double estimatedMonthlyCost;
    private int totalSavedIdleHours;
    private double totalSavedCost;
    private String pricingSource;
    private String pricingSourceLabel;
    private String pricingNote;
    private String fallbackReason;
    private List<InstanceCostItem> topCostInstances;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InstanceCostItem {
        private Long ecsId;
        private String name;
        private String flavor;
        private String status;
        private double hourlyCost;
        private double dailyCost;
        private boolean autoShutdownEnabled;
        private int savedIdleHours;
    }
}
