package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_ecs_instance")
public class CloudEcsInstance {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String cloudInstanceId;
    private String instanceName;
    private String region;
    private String flavorId;
    private Integer vcpu;
    private Integer memoryGb;
    private Integer systemDiskGb;
    private String systemDiskType;
    private String imageId;
    private Long vpcId;
    private Long subnetId;
    private String privateIp;
    private String publicIp;
    private String status;
    private Integer autoShutdownEnabled;
    private Integer autoShutdownHour;
    private LocalDateTime autoShutdownAt;
    private LocalDateTime leaseExpireAt;
    private String leaseAction;
    private LocalDateTime lastStartedAt;
    private Integer savedIdleHours;
    private String authType;
    private Long keypairId;
    private String keypairName;
    private Long securityGroupId;
    private Boolean deletionProtection;
    private String userData;
    private String userDataTemplate;
    private String tagsJson;
    private String remark;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
