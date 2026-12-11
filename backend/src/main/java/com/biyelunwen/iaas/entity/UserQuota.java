package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("user_quota")
public class UserQuota {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Integer maxEcsCount;
    private Integer maxVcpu;
    private Integer maxMemoryGb;
    private Integer maxEvsCount;
    private Integer maxEvsGb;
    private Integer maxObsBuckets;
    private Integer maxEipCount;
    private Integer defaultAutoShutdownHour;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
