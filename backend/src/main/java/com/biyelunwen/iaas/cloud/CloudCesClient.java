package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.vo.MetricSeriesVO;

import java.time.LocalDateTime;
import java.util.List;

public interface CloudCesClient {

    record CesQueryContext(
            LocalDateTime createdAt,
            LocalDateTime lastStartedAt,
            String status,
            String mockLoadProfile
    ) {
        public static CesQueryContext empty() {
            return new CesQueryContext(null, null, "RUNNING", "NORMAL");
        }
    }

    String providerMode();

    default String probeConnectivity() {
        return "CES adapter ready (" + providerMode() + ")";
    }

    List<MetricSeriesVO> queryEcsMetrics(String cloudInstanceId, String instanceName, String range);

    default List<MetricSeriesVO> queryEcsMetrics(String cloudInstanceId,
                                               String instanceName,
                                               String range,
                                               CesQueryContext context) {
        return queryEcsMetrics(cloudInstanceId, instanceName, range);
    }

    double queryLatestMetric(String cloudInstanceId, String instanceName, String metricName);

    default double queryLatestMetric(String cloudInstanceId,
                                     String instanceName,
                                     String metricName,
                                     CesQueryContext context) {
        return queryLatestMetric(cloudInstanceId, instanceName, metricName);
    }
}
