package com.biyelunwen.iaas.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class EcsResizeRequest {

    @NotBlank(message = "目标规格 flavorId 不能为空")
    @JsonAlias({"flavorId", "targetFlavor"})
    private String targetFlavorId;

    /**
     * Optional resize mode supported by Huawei Cloud (e.g. withStopServer).
     */
    private String mode;
}
