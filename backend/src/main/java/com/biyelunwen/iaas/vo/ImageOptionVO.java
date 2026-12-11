package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ImageOptionVO {
    private String id;
    private String name;
    private String osType;
    private String osVersion;
    private Integer minDiskGb;
    private String source;
}
