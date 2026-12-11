package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_vpc")
public class CloudVpc {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String cloudVpcId;
    private String vpcName;
    private String cidrBlock;
    private String region;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
