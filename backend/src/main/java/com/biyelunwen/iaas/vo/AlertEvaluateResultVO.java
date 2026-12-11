package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AlertEvaluateResultVO {

    private int evaluatedRules;
    private int triggeredAlerts;
}
