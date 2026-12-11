package com.biyelunwen.iaas.dto;

import lombok.Data;

import java.util.Map;

@Data
public class EcsTagsUpdateRequest {

    private Map<String, String> tags;
}
