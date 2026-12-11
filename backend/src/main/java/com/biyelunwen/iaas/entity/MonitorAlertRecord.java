package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("monitor_alert_record")
public class MonitorAlertRecord {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long ruleId;
    private Long userId;
    private Long ecsId;
    private String metricName;
    private BigDecimal currentValue;
    private BigDecimal thresholdValue;
    private String alertLevel;
    private String message;
    private Integer isRead;
    private String handleStatus;
    private String handledBy;
    private String handleNote;
    private LocalDateTime handledAt;
    private LocalDateTime triggeredAt;
}
