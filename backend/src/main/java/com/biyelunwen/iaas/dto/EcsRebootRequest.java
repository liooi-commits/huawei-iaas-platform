package com.biyelunwen.iaas.dto;

import lombok.Data;

@Data
public class EcsRebootRequest {

    /**
     * Reboot type: SOFT (default) or HARD.
     */
    private String type = "SOFT";
}
