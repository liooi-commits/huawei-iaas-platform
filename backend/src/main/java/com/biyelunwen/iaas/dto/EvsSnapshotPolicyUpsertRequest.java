package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EvsSnapshotPolicyUpsertRequest {

    @NotBlank(message = "策略名称不能为空")
    @Size(min = 2, max = 64, message = "策略名称长度需在 2~64 字符之间")
    private String policyName;

    @NotBlank(message = "执行频率不能为空")
    private String frequency;

    @Min(value = 1, message = "星期几必须在 1~7 之间")
    @Max(value = 7, message = "星期几必须在 1~7 之间")
    private Integer dayOfWeek;

    @NotNull(message = "执行整点不能为空")
    @Min(value = 0, message = "执行整点必须在 0~23 之间")
    @Max(value = 23, message = "执行整点必须在 0~23 之间")
    private Integer runHour;

    @NotNull(message = "最大保留份数不能为空")
    @Min(value = 1, message = "最大保留份数必须在 1~30 之间")
    @Max(value = 30, message = "最大保留份数必须在 1~30 之间")
    private Integer maxRetainCount;

    private Boolean enabled = Boolean.TRUE;
}
