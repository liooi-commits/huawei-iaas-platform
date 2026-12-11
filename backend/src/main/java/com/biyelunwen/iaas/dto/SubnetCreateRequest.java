package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SubnetCreateRequest {

    @NotNull(message = "所属VPC不能为空")
    private Long vpcId;

    @NotBlank(message = "子网名称不能为空")
    @Size(min = 2, max = 64, message = "子网名称长度需在2-64位之间")
    private String subnetName;

    @NotBlank(message = "子网CIDR不能为空")
    private String cidrBlock;

    @NotBlank(message = "网关IP不能为空")
    private String gatewayIp;

    private String availabilityZone;
}
