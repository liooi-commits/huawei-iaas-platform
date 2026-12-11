package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("monitor_alert_rule")
public class MonitorAlertRule {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String ruleName;
    private Long ecsId;
    private String metricName;
    private String comparisonOperator;
    private BigDecimal thresholdValue;
    private Integer periodSeconds;
    private String alertLevel;
    private Integer enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
