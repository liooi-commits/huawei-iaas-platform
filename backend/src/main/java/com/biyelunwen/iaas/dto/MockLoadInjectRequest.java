package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class MockLoadInjectRequest {

    @NotBlank(message = "模拟负载类型不能为空")
    private String profile;
}
