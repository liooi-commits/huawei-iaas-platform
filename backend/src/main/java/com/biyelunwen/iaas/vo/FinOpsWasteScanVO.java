package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FinOpsWasteScanVO {

    private String scannedAt;
    private int idleDays;
    private int snapshotIdleDays;
    private int totalWasteCount;
    private BigDecimal totalMonthlyWaste;
    private BigDecimal totalAnnualWaste;
    private String currency;
    private String pricingSource;
    private String pricingSourceLabel;
    private List<CategorySummary> categorySummaries;
    private List<WasteItem> items;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CategorySummary {
        private String category;
        private String categoryLabel;
        private int count;
        private BigDecimal monthlyWaste;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WasteItem {
        private String category;
        private String categoryLabel;
        private String resourceType;
        private Long resourceId;
        private String resourceName;
        private String ownerUsername;
        private String specSummary;
        private long idleDaysActual;
        private BigDecimal estimatedMonthlyWaste;
        private String suggestion;
        private String fixRoute;
    }
}
