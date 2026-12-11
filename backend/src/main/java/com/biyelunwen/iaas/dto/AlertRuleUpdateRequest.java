package com.biyelunwen.iaas.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AlertRuleUpdateRequest {

    @Size(max = 128, message = "告警规则名称长度不能超过 128 个字符")
    @JsonAlias("ruleName")
    private String name;

    private String metricName;

    @JsonAlias("comparisonOperator")
    private String comparisonOp;

    @DecimalMin(value = "0", inclusive = true, message = "告警阈值不能为负数")
    @JsonAlias("thresholdValue")
    private BigDecimal threshold;

    @JsonAlias("alertLevel")
    private String severity;

    @Positive(message = "评估周期必须为正整数")
    private Integer periodSeconds;

    private Boolean enabled;
}
