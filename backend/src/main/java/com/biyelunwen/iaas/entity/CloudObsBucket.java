package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_obs_bucket")
public class CloudObsBucket {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String bucketName;
    private String region;
    private String storageClass;
    private String acl;
    private Integer objectCount;
    private Long totalSizeBytes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
