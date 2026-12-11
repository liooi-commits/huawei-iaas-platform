package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.vo.AlertEvaluateResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AlertEvaluationScheduler {

    private final AlertEvaluationService alertEvaluationService;
    private final IaasProperties iaasProperties;

    @Scheduled(cron = "${iaas.scheduler.alert-eval-cron:0 0/2 * * * ?}")
    public void runAlertEvaluation() {
        if (iaasProperties.getScheduler() != null && !iaasProperties.getScheduler().isAlertEvalEnabled()) {
            return;
        }
        AlertEvaluateResultVO result = alertEvaluationService.evaluateAllEnabledRules();
        if (result.getTriggeredAlerts() > 0) {
            log.info("Scheduled CES alert evaluation finished: evaluatedRules={}, triggeredAlerts={}",
                    result.getEvaluatedRules(), result.getTriggeredAlerts());
        }
    }
}
