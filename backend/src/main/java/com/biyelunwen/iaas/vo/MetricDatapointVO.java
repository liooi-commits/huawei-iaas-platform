package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MetricDatapointVO {

    private Long timestamp;
    private Double value;
}
