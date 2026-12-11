package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecurityGroupRuleTemplateVO {

    private String id;
    private String name;
    private String direction;
    private String protocol;
    private String portRange;
    private String suggestedCidr;
    private String description;
    private boolean highRiskIfOpenAll;
}
