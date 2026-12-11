package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_subnet")
public class CloudSubnet {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long vpcId;
    private String cloudSubnetId;
    private String subnetName;
    private String cidrBlock;
    private String gatewayIp;
    private String availabilityZone;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
