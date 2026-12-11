package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class EcsAutoShutdownRequest {

    @NotNull(message = "自动关机开关不能为空")
    private Boolean autoShutdownEnabled;

    @Min(value = 0, message = "自动关机小时需在0-23之间")
    @Max(value = 23, message = "自动关机小时需在0-23之间")
    private Integer autoShutdownHour;
}
