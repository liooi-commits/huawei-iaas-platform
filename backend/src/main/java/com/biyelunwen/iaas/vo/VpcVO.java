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
public class VpcVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String cloudVpcId;
    private String vpcName;
    private String cidrBlock;
    private String region;
    private String status;
    private Integer subnetCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
