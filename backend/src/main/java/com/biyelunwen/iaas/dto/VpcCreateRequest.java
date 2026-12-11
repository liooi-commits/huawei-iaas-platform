package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class VpcCreateRequest {

    @NotBlank(message = "VPC名称不能为空")
    @Size(min = 2, max = 64, message = "VPC名称长度需在2-64位之间")
    private String vpcName;

    @NotBlank(message = "CIDR网段不能为空")
    private String cidrBlock;

    private String region;
}
