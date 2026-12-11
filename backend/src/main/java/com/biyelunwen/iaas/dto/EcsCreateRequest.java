package com.biyelunwen.iaas.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class EcsCreateRequest {

    @NotBlank(message = "云主机名称不能为空")
    @Size(min = 2, max = 64, message = "云主机名称长度需在2-64位之间")
    private String instanceName;

    private String region;

    private String availabilityZone;

    @JsonAlias("flavor")
    private String flavorId;

    @Min(value = 1, message = "vCPU至少为1核")
    @Max(value = 64, message = "vCPU不能超过64核")
    private Integer vcpu;

    @Min(value = 1, message = "内存至少为1GB")
    @Max(value = 256, message = "内存不能超过256GB")
    private Integer memoryGb;

    @Min(value = 40, message = "系统盘容量最小为40GB")
    @Max(value = 200, message = "系统盘容量最大为200GB")
    private Integer systemDiskGb = 40;

    private String systemDiskType = "GPSSD";

    private Boolean autoMatchOfficialFlavor = Boolean.FALSE;

    private String imageId;

    private Long privateImageId;

    @AssertTrue(message = "镜像ID不能为空")
    public boolean isImageSpecified() {
        return privateImageId != null || (imageId != null && !imageId.trim().isEmpty());
    }

    private String authType;
    private Long keypairId;

    private Long vpcId;
    private Long subnetId;
    private Long securityGroupId;
    private Boolean autoCreateDefaultNetwork = Boolean.FALSE;

    private Boolean allocateEip = Boolean.FALSE;

    @Min(value = 1, message = "EIP 带宽至少为 1 Mbps")
    @Max(value = 300, message = "EIP 带宽不能超过 300 Mbps")
    private Integer eipBandwidthMbps = 5;

    private Boolean deletionProtection = Boolean.FALSE;

    @Size(max = 16384, message = "Cloud-Init userData 长度不能超过 16384 位")
    private String userData;

    private String userDataTemplate;

    private String adminPassword;

    private Boolean autoShutdownEnabled;

    @Min(value = 0, message = "自动关机小时需在0-23之间")
    @Max(value = 23, message = "自动关机小时需在0-23之间")
    private Integer autoShutdownHour;

    private Boolean permanent;

    @Max(value = 720, message = "租约时长最长为720小时")
    private Integer leaseHours;

    private String leaseAction = "STOP";

    @Size(max = 255, message = "备注长度不能超过255位")
    private String remark;

    private Map<String, String> tags;
}
