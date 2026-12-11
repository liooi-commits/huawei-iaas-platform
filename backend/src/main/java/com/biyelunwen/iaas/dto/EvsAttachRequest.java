package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EvsAttachRequest {

    @NotNull(message = "目标云主机ID不能为空")
    private Long ecsId;

    @Size(max = 32, message = "挂载点名称过长")
    private String deviceName;
}
