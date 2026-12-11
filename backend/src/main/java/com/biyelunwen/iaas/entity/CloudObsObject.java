package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_obs_object")
public class CloudObsObject {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long bucketId;
    private Long userId;
    private String objectKey;
    private Long sizeBytes;
    private String contentType;
    private String etag;
    private String storagePath;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
