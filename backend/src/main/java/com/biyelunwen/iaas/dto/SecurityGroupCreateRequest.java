package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SecurityGroupCreateRequest {

    @NotBlank(message = "安全组名称不能为空")
    @Size(min = 2, max = 64, message = "安全组名称长度需在2-64位之间")
    private String sgName;

    private Long vpcId;

    @Size(max = 255, message = "描述长度不能超过255位")
    private String description;
}
