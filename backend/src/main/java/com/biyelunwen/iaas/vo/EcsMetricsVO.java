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
public class EcsMetricsVO {

    private Long ecsId;
    private String cloudInstanceId;
    private String instanceName;
    private String status;
    private String range;
    private LocalDateTime fetchedAt;
    private LocalDateTime createdAt;
    private LocalDateTime monitoringStartAt;
    private String mockLoadProfile;
    private List<MetricSeriesVO> metrics;
}
