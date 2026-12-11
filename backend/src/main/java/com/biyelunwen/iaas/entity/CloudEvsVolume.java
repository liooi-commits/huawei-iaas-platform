package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_evs_volume")
public class CloudEvsVolume {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String cloudVolumeId;
    private String volumeName;
    private String volumeType;
    private Integer sizeGb;
    private String availabilityZone;
    private String status;
    private Long attachedEcsId;
    private String deviceName;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
