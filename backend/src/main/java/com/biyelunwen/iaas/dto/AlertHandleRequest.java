package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AlertHandleRequest {

    @NotBlank(message = "处理状态不能为空")
    private String handleStatus;

    @Size(max = 255, message = "处理备注长度不能超过 255 字符")
    private String handleNote;
}
