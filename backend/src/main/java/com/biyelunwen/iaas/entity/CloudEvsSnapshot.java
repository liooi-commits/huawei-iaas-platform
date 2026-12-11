package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_evs_snapshot")
public class CloudEvsSnapshot {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long volumeId;
    private String cloudSnapshotId;
    private String name;
    private String description;
    private Integer sizeGb;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
