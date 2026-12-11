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
public class SecurityGroupVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String cloudSgId;
    private String sgName;
    private Long vpcId;
    private String vpcName;
    private String description;
    private Integer ruleCount;
    private Integer highRiskRuleCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
