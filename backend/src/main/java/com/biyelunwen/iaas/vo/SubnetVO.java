package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubnetVO {

    private Long id;
    private Long userId;
    private Long vpcId;
    private String vpcName;
    private String cloudSubnetId;
    private String subnetName;
    private String cidrBlock;
    private String gatewayIp;
    private String availabilityZone;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
