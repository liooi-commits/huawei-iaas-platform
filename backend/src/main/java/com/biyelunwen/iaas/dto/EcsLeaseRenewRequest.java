package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class EcsLeaseRenewRequest {

    @NotNull(message = "续期时长不能为空")
    @Max(value = 720, message = "续期时长最长为720小时")
    private Integer extendHours;

    private String leaseAction;
}
