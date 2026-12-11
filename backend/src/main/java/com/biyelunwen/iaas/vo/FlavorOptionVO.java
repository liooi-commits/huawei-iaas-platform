package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class FlavorOptionVO {
    private String flavorId;
    private String name;
    private Integer vcpu;
    private Integer memoryGb;
    private Double hourlyPrice;
    private String description;
    private String source;
}
