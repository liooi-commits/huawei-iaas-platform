package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class QuotaRequestCreateDTO {

    @NotNull(message = "申请最大 ECS 数量不能为空")
    @Min(value = 1, message = "申请最大 ECS 数量不能小于 1")
    private Integer requestedMaxEcsCount;

    @NotNull(message = "申请最大 vCPU 核数不能为空")
    @Min(value = 1, message = "申请最大 vCPU 核数不能小于 1")
    private Integer requestedMaxVcpu;

    @NotNull(message = "申请最大内存(GB)不能为空")
    @Min(value = 1, message = "申请最大内存不能小于 1")
    private Integer requestedMaxMemoryGb;

    @NotNull(message = "申请最大云硬盘容量(GB)不能为空")
    @Min(value = 10, message = "申请最大云硬盘容量不能小于 10")
    private Integer requestedMaxEvsGb;

    @NotNull(message = "申请最大 EIP 数量不能为空")
    @Min(value = 1, message = "申请最大 EIP 数量不能小于 1")
    private Integer requestedMaxEipCount;

    @NotBlank(message = "请填写扩容申请理由")
    @Size(max = 500, message = "申请理由不能超过 500 个字符")
    private String reason;
}
