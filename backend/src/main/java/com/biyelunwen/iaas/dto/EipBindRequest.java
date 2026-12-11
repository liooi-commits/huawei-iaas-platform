package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class EipBindRequest {

    @NotNull(message = "目标云主机ID不能为空")
    private Long ecsId;
}
