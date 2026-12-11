package com.biyelunwen.iaas.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EcsReinstallOsRequest {

    private String authType;

    @JsonAlias("adminPass")
    private String adminPassword;

    private Long keypairId;

    @Size(max = 16384, message = "Cloud-Init userData 长度不能超过 16384 位")
    private String userData;

    private String userDataTemplate;
}
