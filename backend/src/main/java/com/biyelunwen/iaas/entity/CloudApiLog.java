package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_api_log")
public class CloudApiLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String serviceName;
    private String operation;
    private String region;
    private String cloudMode;
    private Boolean success;
    private Integer httpStatus;
    private String errorCode;
    private String errorCategory;
    private String errorMessage;
    private String requestId;
    private Integer retryCount;
    private Long latencyMs;
    private String triggeredBy;
    private LocalDateTime createdAt;
}
