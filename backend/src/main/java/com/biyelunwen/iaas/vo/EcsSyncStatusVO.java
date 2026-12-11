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
public class EcsSyncStatusVO {

    private Long ecsId;
    private String instanceName;
    private String previousStatus;
    private String currentStatus;
    private boolean drifted;
    private LocalDateTime syncedAt;
    private String message;
}
