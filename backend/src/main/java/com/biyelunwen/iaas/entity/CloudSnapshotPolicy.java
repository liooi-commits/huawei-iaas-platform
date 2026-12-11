package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_snapshot_policy")
public class CloudSnapshotPolicy {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long volumeId;
    private String policyName;
    private String frequency;
    private Integer dayOfWeek;
    private Integer runHour;
    private Integer maxRetainCount;
    private Boolean enabled;
    private LocalDateTime lastRunAt;
    private String lastRunStatus;
    private String lastRunMessage;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
