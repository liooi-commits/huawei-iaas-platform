package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_eip")
public class CloudEip {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String cloudEipId;
    private String publicIp;
    private Integer bandwidthMbps;
    private String chargeMode;
    private String status;
    private Long boundEcsId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
