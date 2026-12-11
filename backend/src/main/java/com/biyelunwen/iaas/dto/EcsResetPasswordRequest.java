package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EcsResetPasswordRequest {

    @NotBlank(message = "新密码不能为空")
    @Size(min = 8, max = 26, message = "新密码长度需在8-26位之间")
    private String newPassword;
}
