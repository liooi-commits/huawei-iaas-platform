package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class QuotaUpdateRequest {

    @NotNull(message = "最大ECS数量不能为空")
    @Min(value = 0, message = "最大ECS数量不能小于0")
    private Integer maxEcsCount;

    @NotNull(message = "最大vCPU核数不能为空")
    @Min(value = 0, message = "最大vCPU核数不能小于0")
    private Integer maxVcpu;

    @NotNull(message = "最大内存(GB)不能为空")
    @Min(value = 0, message = "最大内存不能小于0")
    private Integer maxMemoryGb;

    @Min(value = 0, message = "最大云硬盘数量不能小于0")
    private Integer maxEvsCount;

    @NotNull(message = "最大云硬盘容量(GB)不能为空")
    @Min(value = 0, message = "最大云硬盘容量不能小于0")
    private Integer maxEvsGb;

    @Min(value = 0, message = "最大OBS桶数量不能小于0")
    private Integer maxObsBuckets;

    @NotNull(message = "最大EIP数量不能为空")
    @Min(value = 0, message = "最大EIP数量不能小于0")
    private Integer maxEipCount;

    @NotNull(message = "默认自动关机小时数不能为空")
    @Min(value = 0, message = "默认自动关机小时数不能小于0")
    @Max(value = 168, message = "默认自动关机小时数不能超过168")
    private Integer defaultAutoShutdownHour;
}
