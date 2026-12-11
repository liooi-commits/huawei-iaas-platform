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
public class SecurityComplianceVO {

    private int score;
    private String grade;
    private String checkedAt;
    private int scannedResourceCount;
    private int totalRuleCount;
    private int passedRuleCount;
    private int highRiskCount;
    private int mediumRiskCount;
    private int lowRiskCount;
    private List<RuleSummary> ruleSummaries;
    private List<Finding> findings;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RuleSummary {
        private String ruleCode;
        private String ruleName;
        private String severity;
        private boolean passed;
        private int affectedCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Finding {
        private String ruleCode;
        private String severity;
        private String resourceType;
        private Long resourceId;
        private String resourceName;
        private String ownerUsername;
        private String title;
        private String detail;
        private String remediation;
        private String fixRoute;
    }
}
