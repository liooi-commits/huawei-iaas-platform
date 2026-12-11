package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuotaUsageVO {

    private Long userId;
    private String username;
    private String nickname;

    private Integer maxEcsCount;
    private Integer usedEcsCount;

    private Integer maxVcpu;
    private Integer usedVcpu;

    private Integer maxMemoryGb;
    private Integer usedMemoryGb;

    private Integer maxEvsCount;
    private Integer usedEvsCount;

    private Integer maxEvsGb;
    private Integer usedEvsGb;

    private Integer maxObsBuckets;
    private Integer usedObsBuckets;

    private Integer maxEipCount;
    private Integer usedEipCount;

    private Integer defaultAutoShutdownHour;
}
