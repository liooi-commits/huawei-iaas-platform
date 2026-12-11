package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AvailabilityZoneVO {
    private String code;
    private String name;
    private boolean available;
}
