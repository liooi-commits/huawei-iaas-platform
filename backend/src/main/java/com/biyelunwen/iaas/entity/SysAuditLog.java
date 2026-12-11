package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_audit_log")
public class SysAuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String username;
    private String module;
    private String action;
    private String targetType;
    private String targetId;
    private String requestMethod;

    @TableField("request_path")
    private String requestUri;

    private String requestParams;
    private String status;
    private Integer responseCode;

    @TableField("error_message")
    private String errorMsg;

    private String clientIp;

    @TableField("duration_ms")
    private Long costMs;

    private LocalDateTime createdAt;
}
