package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MetricSeriesVO {

    private String metricName;
    private String label;
    private String unit;
    private Double latestValue;
    private Double avgValue;
    private Double maxValue;
    private List<MetricDatapointVO> datapoints;
}
