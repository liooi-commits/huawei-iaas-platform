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
public class CloudConnectivityVO {

    private String cloudMode;
    private String region;
    private boolean projectIdConfigured;
    private boolean akConfigured;
    private boolean skConfigured;
    private String overallStatus;
    private String diagnosticSummary;
    private LocalDateTime checkedAt;
    private Long totalLatencyMs;
    private Integer discoveredProjectCount;
    private String matchedProjectId;
    private List<String> availableRegions;
    private String projectIdSource;
    private List<ServiceProbeVO> services;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ServiceProbeVO {
        private String serviceName;
        private String status;
        private Long latencyMs;
        private String message;
        private String diagnosticCategory;
        private String remediationHint;
    }
}
