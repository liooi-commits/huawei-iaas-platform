package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import lombok.Data;

@Data
public class EcsLeaseRequest {

    private Boolean permanent;

    @Max(value = 720, message = "租约时长最长为720小时")
    private Integer leaseHours;

    @Max(value = 720, message = "续期时长最长为720小时")
    private Integer extendHours;

    private String leaseAction = "STOP";
}
