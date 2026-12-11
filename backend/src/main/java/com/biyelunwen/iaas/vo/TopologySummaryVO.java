package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopologySummaryVO {

    private int vpcCount;
    private int subnetCount;
    private int ecsCount;
    private int evsCount;
    private int eipCount;
    private int alertingEcsCount;
}
