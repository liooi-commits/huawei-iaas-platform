package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcsBatchActionResultVO {

    private String action;
    private int total;
    private int succeededCount;
    private int failedCount;
    private List<BatchItemResult> items;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BatchItemResult {
        private Long ecsId;
        private String instanceName;
        private boolean success;
        private String message;
    }
}
