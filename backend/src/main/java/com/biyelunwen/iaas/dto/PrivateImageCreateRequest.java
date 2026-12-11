package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class PrivateImageCreateRequest {

    @NotNull(message = "源云主机 ID 不能为空")
    private Long ecsId;

    @NotBlank(message = "私有镜像名称不能为空")
    @Size(min = 2, max = 64, message = "私有镜像名称长度需在 2-64 位之间")
    private String name;

    @Size(max = 255, message = "镜像描述长度不能超过 255 位")
    private String description;
}
