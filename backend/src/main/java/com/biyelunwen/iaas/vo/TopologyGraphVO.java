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
public class TopologyGraphVO {

    private List<TopologyNodeVO> nodes;
    private List<TopologyLinkVO> links;
    private TopologySummaryVO summary;
}
