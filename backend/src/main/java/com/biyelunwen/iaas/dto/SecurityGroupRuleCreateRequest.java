package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SecurityGroupRuleCreateRequest {

    @NotBlank(message = "规则方向不能为空")
    private String direction;

    private String ethertype = "IPv4";

    @NotBlank(message = "协议类型不能为空")
    private String protocol;

    private String portRange;

    @NotBlank(message = "远端CIDR不能为空")
    private String remoteCidr;

    private String action = "allow";

    @Min(value = 1, message = "优先级范围1-100")
    @Max(value = 100, message = "优先级范围1-100")
    private Integer priority = 1;
}
