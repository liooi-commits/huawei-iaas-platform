package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.CesMetricSupport.MetricDefinition;
import com.biyelunwen.iaas.util.CesMetricSupport.RangeSpec;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.vo.MetricDatapointVO;
import com.biyelunwen.iaas.vo.MetricSeriesVO;
import com.huaweicloud.sdk.ces.v1.CesClient;
import com.huaweicloud.sdk.ces.v1.model.Datapoint;
import com.huaweicloud.sdk.ces.v1.model.ListMetricsRequest;
import com.huaweicloud.sdk.ces.v1.model.ListMetricsResponse;
import com.huaweicloud.sdk.ces.v1.model.ShowMetricDataRequest;
import com.huaweicloud.sdk.ces.v1.model.ShowMetricDataResponse;
import com.huaweicloud.sdk.ces.v1.region.CesRegion;
import com.huaweicloud.sdk.core.auth.BasicCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudCesClient implements CloudCesClient {

    private static final String ECS_NAMESPACE = "SYS.ECS";

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile CesClient cesClient;

    @Autowired
    public HuaweiCloudCesClient(CloudProperties cloudProperties,
                                @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudCesClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudCesClient(CloudProperties cloudProperties, CesClient cesClient) {
        this(cloudProperties, null, null, null);
        this.cesClient = cesClient;
    }

    private <T> T call(String operation, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("CES", operation, true, action);
        }
        return action.get();
    }

    @Override
    public String providerMode() {
        return "huaweicloud:" + cloudProperties.getHuaweicloud().getRegion();
    }

    @Override
    public String probeConnectivity() {
        try {
            ListMetricsResponse resp = call("probeConnectivity",
                    () -> getClient().listMetrics(new ListMetricsRequest().withLimit(1)));
            int count = resp != null && resp.getMetrics() != null ? resp.getMetrics().size() : 0;
            return "CES 云监控 API 连通正常（探测指标样本: " + count + "）";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("CES 连通性探测失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 CES SDK 异常: " + ex.getMessage());
        }
    }

    private CesClient getClient() {
        if (cesClient == null) {
            synchronized (this) {
                if (cesClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
                    String resolvedProjectId = cloudProjectResolver != null
                            ? cloudProjectResolver.resolveProjectId()
                            : hc.getProjectId();
                    if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                            || !StringUtils.hasText(resolvedProjectId)) {
                        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                                "华为云 AK/SK 或 ProjectId 未配置，无法调用真实 CES 接口");
                    }
                    BasicCredentials credentials = new BasicCredentials()
                            .withAk(hc.getAk())
                            .withSk(hc.getSk())
                            .withProjectId(resolvedProjectId);
                    cesClient = CesClient.newBuilder()
                            .withCredential(credentials)
                            .withRegion(CesRegion.valueOf(hc.getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return cesClient;
    }

    @Override
    public List<MetricSeriesVO> queryEcsMetrics(String cloudInstanceId, String instanceName, String range) {
        RangeSpec rangeSpec = CesMetricSupport.requireRange(range);
        long toMs = System.currentTimeMillis();
        long fromMs = toMs - rangeSpec.durationSeconds() * 1000L;

        List<MetricSeriesVO> result = new ArrayList<>(CesMetricSupport.CORE_METRICS.size());
        for (MetricDefinition def : CesMetricSupport.CORE_METRICS) {
            result.add(fetchMetricSeries(cloudInstanceId, def, rangeSpec, fromMs, toMs));
        }
        return result;
    }

    @Override
    public double queryLatestMetric(String cloudInstanceId, String instanceName, String metricName) {
        MetricDefinition def = CesMetricSupport.requireMetric(metricName);
        RangeSpec rangeSpec = CesMetricSupport.requireRange("15m");
        long toMs = System.currentTimeMillis();
        long fromMs = toMs - rangeSpec.durationSeconds() * 1000L;
        MetricSeriesVO series = fetchMetricSeries(cloudInstanceId, def, rangeSpec, fromMs, toMs);
        return series.getLatestValue() == null ? 0.0 : series.getLatestValue();
    }

    private MetricSeriesVO fetchMetricSeries(String cloudInstanceId,
                                             MetricDefinition def,
                                             RangeSpec rangeSpec,
                                             long fromMs,
                                             long toMs) {
        try {
            ShowMetricDataRequest request = new ShowMetricDataRequest()
                    .withNamespace(ECS_NAMESPACE)
                    .withMetricName(def.metricName())
                    .withDim0("instance_id," + cloudInstanceId)
                    .withFilter(ShowMetricDataRequest.FilterEnum.AVERAGE)
                    .withPeriod(rangeSpec.cesPeriod())
                    .withFrom(fromMs)
                    .withTo(toMs);

            ShowMetricDataResponse response = call("showMetricData", () -> getClient().showMetricData(request));
            List<Datapoint> rawPoints = response == null || response.getDatapoints() == null
                    ? List.of()
                    : response.getDatapoints();

            List<MetricDatapointVO> datapoints = rawPoints.stream()
                    .filter(dp -> dp.getTimestamp() != null)
                    .sorted(Comparator.comparing(Datapoint::getTimestamp))
                    .map(dp -> {
                        Double rawVal = dp.getAverage() != null ? dp.getAverage() : dp.getMax();
                        double value = rawVal == null ? 0.0 : rawVal;
                        if (def.bytesPerSecond() && !"KB/s".equalsIgnoreCase(dp.getUnit())) {
                            value = value / 1024.0;
                        }
                        return new MetricDatapointVO(dp.getTimestamp(), CesMetricSupport.round2(value));
                    })
                    .toList();

            return CesMetricSupport.buildSeries(def, datapoints);
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("华为云 CES 查询失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                    "华为云 CES SDK 异常: " + ex.getMessage());
        }
    }
}
