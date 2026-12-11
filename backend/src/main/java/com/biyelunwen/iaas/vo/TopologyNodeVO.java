package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopologyNodeVO {

    private String id;
    private Long resourceId;
    private String name;
    private String category;
    private String status;
    private int unreadAlertCount;
    private String routePath;
    private Map<String, Object> meta;
}
