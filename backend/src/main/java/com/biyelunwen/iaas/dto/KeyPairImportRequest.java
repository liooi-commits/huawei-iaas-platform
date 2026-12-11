package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class KeyPairImportRequest {

    @NotBlank(message = "密钥对名称不能为空")
    @Pattern(regexp = "^[a-zA-Z0-9_-]{2,48}$", message = "密钥对名称仅支持 2-48 位字母、数字、下划线或连字符")
    private String name;

    @NotBlank(message = "SSH 公钥不能为空")
    private String publicKey;
}
