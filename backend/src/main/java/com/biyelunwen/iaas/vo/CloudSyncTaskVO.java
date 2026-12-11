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
public class CloudSyncTaskVO {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_PARTIAL_SUCCESS = "PARTIAL_SUCCESS";
    public static final String STATUS_FAILED = "FAILED";

    private String taskId;
    private String status;
    private int progressPercent;
    private int currentWave;
    private int totalWaves;
    private String cloudMode;
    private String region;
    private Long ownerUserId;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private int totalDiscovered;
    private int totalImported;
    private int totalUpdated;
    private int totalSkipped;
    private int totalFailed;
    private boolean truncated;
    private String errorMessage;
    private List<CloudResourceSyncVO.ResourceSyncDetailVO> details;
}
