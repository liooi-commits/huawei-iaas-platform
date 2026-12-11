package com.biyelunwen.iaas.dto;

import lombok.Data;

import java.util.List;

@Data
public class CloudResourceSyncRequest {
    private List<String> resourceTypes;
    private Long ownerUserId;
}
