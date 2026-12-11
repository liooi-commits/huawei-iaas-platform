package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class EvsResizeRequest {

    @NotNull(message = "目标容量不能为空")
    @Min(value = 10, message = "云硬盘目标容量最小为 10 GB")
    @Max(value = 32768, message = "云硬盘目标容量最大为 32768 GB")
    private Integer newSizeGb;
}
