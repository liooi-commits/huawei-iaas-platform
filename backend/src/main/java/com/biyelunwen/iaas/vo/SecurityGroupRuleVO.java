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
public class SecurityGroupRuleVO {

    private Long id;
    private Long sgId;
    private String cloudRuleId;
    private String direction;
    private String ethertype;
    private String protocol;
    private String portRange;
    private String remoteCidr;
    private String action;
    private Integer priority;
    private String riskLevel;
    private String riskMessage;
    private LocalDateTime createdAt;
}
