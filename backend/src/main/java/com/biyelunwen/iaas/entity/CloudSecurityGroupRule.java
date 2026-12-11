package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_security_group_rule")
public class CloudSecurityGroupRule {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sgId;
    private String cloudRuleId;
    private String direction;
    private String ethertype;
    private String protocol;
    private String portRange;
    private String remoteIpPrefix;
    private String action;
    private Integer priority;
    private LocalDateTime createdAt;
}
