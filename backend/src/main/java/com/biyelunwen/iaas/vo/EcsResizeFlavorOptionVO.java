package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcsResizeFlavorOptionVO {

    private String flavorId;
    private String name;
    private Integer vcpu;
    private Integer memoryGb;
    private Boolean current;
    private Boolean available;
    private Boolean quotaAllowed;
    private String quotaReason;
    private BigDecimal hourlyPrice;
    private BigDecimal monthlyPrice;
    private BigDecimal hourlyDiff;
    private BigDecimal monthlyDiff;
    private String pricingSource;
    private String pricingSourceLabel;
    private String pricingNote;
}
