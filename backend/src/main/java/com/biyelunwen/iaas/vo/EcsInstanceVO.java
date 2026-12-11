package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcsInstanceVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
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
    private Long securityGroupId;
    private String vpcName;
    private String subnetName;
    private String securityGroupName;
    private String authType;
    private Long keypairId;
    private String keypairName;
    private Boolean deletionProtection;
    private String userDataTemplate;
    private Boolean hasUserData;
    private String privateIp;
    private String publicIp;
    private String status;
    private Boolean autoShutdownEnabled;
    private Integer autoShutdownHour;
    private LocalDateTime autoShutdownAt;
    private LocalDateTime leaseExpireAt;
    private String leaseAction;
    private LocalDateTime lastStartedAt;
    private Integer savedIdleHours;
    private String remark;
    private Map<String, String> tags;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
