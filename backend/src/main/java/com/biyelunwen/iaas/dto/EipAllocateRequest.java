package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class EipAllocateRequest {

    @NotNull(message = "带宽大小不能为空")
    @Min(value = 1, message = "带宽最小为1Mbps")
    @Max(value = 300, message = "带宽最大为300Mbps")
    private Integer bandwidthMbps;

    @Pattern(regexp = "traffic|bandwidth", message = "计费模式仅支持 traffic/bandwidth")
    private String chargeMode = "traffic";

    private String region;
}
