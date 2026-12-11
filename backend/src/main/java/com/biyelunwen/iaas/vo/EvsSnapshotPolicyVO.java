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
public class EvsSnapshotPolicyVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private Long volumeId;
    private String volumeName;
    private String volumeStatus;
    private Integer volumeSizeGb;
    private Long currentSnapshotCount;
    private String policyName;
    private String frequency;
    private Integer dayOfWeek;
    private Integer runHour;
    private Integer maxRetainCount;
    private Boolean enabled;
    private LocalDateTime lastRunAt;
    private String lastRunStatus;
    private String lastRunMessage;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
