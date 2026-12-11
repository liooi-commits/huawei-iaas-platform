package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class ObsBucketCreateRequest {

    @NotBlank(message = "存储桶名称不能为空")
    @Pattern(regexp = "^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$",
            message = "存储桶名称必须为3-63位小写字母、数字或中划线，且以字母或数字开头和结尾")
    private String bucketName;

    private String region;

    @Pattern(regexp = "STANDARD|WARM|COLD", message = "存储类型仅支持 STANDARD/WARM/COLD")
    private String storageClass = "STANDARD";

    @Pattern(regexp = "PRIVATE|PUBLIC_READ", message = "权限策略仅支持 PRIVATE/PUBLIC_READ")
    private String acl = "PRIVATE";
}
