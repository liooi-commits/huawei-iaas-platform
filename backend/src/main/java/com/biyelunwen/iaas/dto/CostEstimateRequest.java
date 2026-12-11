package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class CostEstimateRequest {

    @NotNull(message = "vCPU 核数不能为空")
    @Min(value = 1, message = "vCPU 至少为 1 核")
    private Integer vcpu;

    @NotNull(message = "内存大小不能为空")
    @Min(value = 1, message = "内存至少为 1 GB")
    private Integer memoryGb;

    @Min(value = 40, message = "系统盘容量最小为 40 GB")
    @Max(value = 200, message = "系统盘容量最大为 200 GB")
    private Integer systemDiskGb = 40;

    private String systemDiskType = "GPSSD";

    private Boolean autoMatchOfficialFlavor = Boolean.FALSE;
}
