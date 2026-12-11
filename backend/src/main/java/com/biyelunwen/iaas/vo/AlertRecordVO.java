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
public class AlertRecordVO {

    private Long id;
    private Long ruleId;
    private String ruleName;
    private Long userId;
    private String ownerUsername;
    private Long ecsId;
    private String ecsName;
    private String metricName;
    private String metricLabel;
    private String unit;
    private BigDecimal currentValue;
    private BigDecimal thresholdValue;
    private String severity;
    private String message;
    private Boolean isRead;
    private String handleStatus;
    private String handledBy;
    private String handleNote;
    private LocalDateTime handledAt;
    private LocalDateTime triggeredAt;
}
