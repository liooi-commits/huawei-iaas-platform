package com.biyelunwen.iaas.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AlertRuleCreateRequest {

    @NotBlank(message = "告警规则名称不能为空")
    @Size(max = 128, message = "告警规则名称长度不能超过 128 个字符")
    @JsonAlias("ruleName")
    private String name;

    @NotNull(message = "目标云主机 ID 不能为空")
    private Long ecsId;

    @NotBlank(message = "监控指标名称不能为空")
    private String metricName;

    @NotBlank(message = "比较运算符不能为空")
    @JsonAlias("comparisonOperator")
    private String comparisonOp;

    @NotNull(message = "告警阈值不能为空")
    @DecimalMin(value = "0", inclusive = true, message = "告警阈值不能为负数")
    @JsonAlias("thresholdValue")
    private BigDecimal threshold;

    @JsonAlias("alertLevel")
    private String severity = "WARNING";

    @Positive(message = "评估周期必须为正整数")
    private Integer periodSeconds = 300;

    private Boolean enabled = Boolean.TRUE;
}
