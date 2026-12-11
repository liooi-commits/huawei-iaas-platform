package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_security_group")
public class CloudSecurityGroup {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String cloudSgId;
    private String sgName;
    private Long vpcId;
    private String description;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
