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
public class AuditLogVO {

    private Long id;
    private Long userId;
    private String username;
    private String module;
    private String action;
    private String requestMethod;
    private String requestUri;
    private String requestParams;
    private String status;
    private Integer responseCode;
    private String errorMsg;
    private String clientIp;
    private Long costMs;
    private LocalDateTime createdAt;
}
