package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CostEstimateVO {

    private String resolvedFlavor;
    private Integer resolvedVcpu;
    private Integer resolvedMemoryGb;
    private boolean officialMatch;
    private String cloudMode;
    private boolean compatibleWithCurrentMode;
    private String compatibilityHint;
    private double computeHourly;
    private double diskHourly;
    private double hourlyCost;
    private double dailyCost;
    private double monthlyCost;
    private String pricingSource;
    private String pricingSourceLabel;
    private String pricingNote;
    private String fallbackReason;
}
