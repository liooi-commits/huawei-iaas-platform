package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AlertRuleVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String name;
    private Long ecsId;
    private String ecsName;
    private String metricName;
    private String metricLabel;
    private String unit;
    private String comparisonOp;
    private BigDecimal threshold;
    private String severity;
    private Integer periodSeconds;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
