package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EvsSnapshotCreateRequest {

    @NotBlank(message = "快照名称不能为空")
    @Size(min = 2, max = 64, message = "快照名称长度需在 2-64 位之间")
    private String name;

    @Size(max = 255, message = "快照描述长度不能超过 255 位")
    private String description;
}
