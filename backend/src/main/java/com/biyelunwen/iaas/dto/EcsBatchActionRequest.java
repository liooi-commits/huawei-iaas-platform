package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class EcsBatchActionRequest {

    @NotEmpty(message = "请至少选择一台云主机")
    @Size(max = 20, message = "单次批量操作最多支持 20 台云主机")
    private List<Long> ecsIds;

    @NotBlank(message = "批量操作类型不能为空")
    private String action;

    private Boolean autoShutdownEnabled;

    @Min(value = 0, message = "自动关机小时需在0-23之间")
    @Max(value = 23, message = "自动关机小时需在0-23之间")
    private Integer autoShutdownHour;
}
