package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EvsCreateRequest {

    @NotBlank(message = "云硬盘名称不能为空")
    @Size(min = 2, max = 64, message = "云硬盘名称长度需在2-64位之间")
    private String name;

    @NotBlank(message = "云硬盘类型不能为空")
    @Pattern(regexp = "SSD|SAS|GPSSD", message = "云硬盘类型仅支持 SSD/SAS/GPSSD")
    private String volumeType;

    @NotNull(message = "容量大小不能为空")
    @Min(value = 10, message = "云硬盘容量最小为10GB")
    @Max(value = 2000, message = "云硬盘容量最大为2000GB")
    private Integer sizeGb;

    private String availabilityZone;
}
