package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CloudResourceSyncVO {

    private String taskId;
    private String status;
    private int progressPercent;
    private int currentWave;
    private boolean truncated;
    private String cloudMode;
    private String region;
    private Long ownerUserId;
    private LocalDateTime syncedAt;
    private int totalDiscovered;
    private int totalImported;
    private int totalUpdated;
    private int totalSkipped;
    private int totalFailed;
    private List<ResourceSyncDetailVO> details;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ResourceSyncDetailVO {
        private String resourceType;
        private Integer wave;
        private int discovered;
        private int imported;
        private int updated;
        private int skipped;
        private int failed;
        private boolean truncated;
        private String status;
        private String errorCategory;
        private String errorMessage;
    }
}
