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
public class EvsVolumeVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String cloudVolumeId;
    private String volumeName;
    private String volumeType;
    private Integer sizeGb;
    private String availabilityZone;
    private String status;
    private Long attachedEcsId;
    private String attachedEcsName;
    private String deviceName;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
