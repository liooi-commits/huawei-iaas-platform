package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_private_image")
public class CloudPrivateImage {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long sourceEcsId;
    private String sourceEcsName;
    private String cloudImageId;
    private String name;
    private String description;
    private String osType;
    private Integer minDiskGb;
    private Long sizeMb;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
