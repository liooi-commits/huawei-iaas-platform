package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvsResizeResponseVO {

    private Long volumeId;
    private String volumeName;
    private Integer previousSizeGb;
    private Integer newSizeGb;
    private String status;
    private boolean onlineExpanded;
    private String osResizeHint;
}
