package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class EvsSnapshotPolicyToggleRequest {

    @NotNull(message = "启用状态不能为空")
    private Boolean enabled;
}
