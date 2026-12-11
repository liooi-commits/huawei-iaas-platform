package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("user_quota_request")
public class UserQuotaRequest {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Integer requestedMaxEcsCount;
    private Integer requestedMaxVcpu;
    private Integer requestedMaxMemoryGb;
    private Integer requestedMaxEvsGb;
    private Integer requestedMaxEipCount;
    private String reason;
    private String status;
    private Long reviewerId;
    private String reviewComment;
    private LocalDateTime reviewedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
