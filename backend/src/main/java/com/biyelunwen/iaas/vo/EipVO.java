package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EipVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String cloudEipId;
    private String publicIp;
    private Integer bandwidthMbps;
    private String chargeMode;
    private String status;
    private Long boundEcsId;
    private String boundEcsName;
    private String boundPrivateIp;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
