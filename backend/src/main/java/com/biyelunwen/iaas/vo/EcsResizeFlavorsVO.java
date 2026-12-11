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
public class EcsResizeFlavorsVO {

    private Long ecsId;
    private String instanceName;
    private String currentFlavorId;
    private Integer currentVcpu;
    private Integer currentMemoryGb;
    private BigDecimal currentHourlyPrice;
    private BigDecimal currentMonthlyPrice;
    private String pricingSource;
    private String pricingSourceLabel;
    private String pricingNote;
    private String fallbackReason;
    private List<EcsResizeFlavorOptionVO> flavors;
}
