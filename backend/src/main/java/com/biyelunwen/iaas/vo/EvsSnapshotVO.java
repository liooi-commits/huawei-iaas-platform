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
public class EvsSnapshotVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private Long volumeId;
    private String volumeName;
    private String volumeStatus;
    private Integer volumeSizeGb;
    private String cloudSnapshotId;
    private String name;
    private String description;
    private Integer sizeGb;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
