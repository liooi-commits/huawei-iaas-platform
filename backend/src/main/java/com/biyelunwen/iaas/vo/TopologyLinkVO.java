package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class TopologyLinkVO {

    private String source;
    private String target;
    private String relation;
}
