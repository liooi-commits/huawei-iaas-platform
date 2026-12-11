package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CloudRegionStatusVO {

    private String regionId;
    private String displayName;
    private String projectId;
    private String projectName;
    private String projectSource;
    private boolean active;
    private boolean available;
}
