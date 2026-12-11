package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CloudApiLogVO {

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
