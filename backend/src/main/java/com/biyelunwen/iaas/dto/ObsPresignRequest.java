package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

@Data
public class ObsPresignRequest {

    @Min(value = 60, message = "临时分享链接有效期最少为 60 秒")
    @Max(value = 86400, message = "临时分享链接有效期最长为 86400 秒（24 小时）")
    private Integer expireSeconds = 900;
}
