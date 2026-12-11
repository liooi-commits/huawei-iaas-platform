package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.config.IaasProperties;
import com.huaweicloud.sdk.core.HttpListener;
import com.huaweicloud.sdk.core.http.HttpConfig;
import com.obs.services.ObsConfiguration;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class HuaweiCloudHttpConfigFactory {

    private static final ThreadLocal<String> LAST_REQUEST_ID = new ThreadLocal<>();

    private final IaasProperties iaasProperties;

    public HuaweiCloudHttpConfigFactory() {
        this(new IaasProperties());
    }

    public HttpConfig buildHttpConfig() {
        IaasProperties.CloudHttp httpProps = iaasProperties != null && iaasProperties.getCloudHttp() != null
                ? iaasProperties.getCloudHttp()
                : new IaasProperties.CloudHttp();
        int connectSec = Math.max(1, (int) Math.ceil(httpProps.getConnectTimeoutMs() / 1000.0));
        int readSec = Math.max(1, (int) Math.ceil(httpProps.getReadTimeoutMs() / 1000.0));

        return HttpConfig.getDefaultHttpConfig()
                .withConnectionTimeout(connectSec)
                .withReadTimeout(readSec)
                .addHttpListener(HttpListener.forResponseListener(response -> {
                    if (response != null) {
                        String reqId = extractRequestId(response.headers());
                        if (StringUtils.hasText(reqId)) {
                            LAST_REQUEST_ID.set(reqId);
                        }
                    }
                }));
    }

    public ObsConfiguration buildObsConfiguration(String endpoint) {
        IaasProperties.CloudHttp httpProps = iaasProperties != null && iaasProperties.getCloudHttp() != null
                ? iaasProperties.getCloudHttp()
                : new IaasProperties.CloudHttp();
        ObsConfiguration config = new ObsConfiguration();
        config.setEndPoint(endpoint);
        config.setConnectionTimeout(Math.max(1000, httpProps.getConnectTimeoutMs()));
        config.setSocketTimeout(Math.max(1000, httpProps.getReadTimeoutMs()));
        config.setMaxErrorRetry(Math.max(0, httpProps.getMaxRetries()));
        return config;
    }

    public int getMaxSyncPages() {
        return iaasProperties != null && iaasProperties.getCloudSync() != null
                ? Math.max(1, iaasProperties.getCloudSync().getMaxPages())
                : 100;
    }

    public int getSyncPageSize() {
        return iaasProperties != null && iaasProperties.getCloudSync() != null
                ? Math.max(1, iaasProperties.getCloudSync().getPageSize())
                : 100;
    }

    public static String consumeLastRequestId() {
        String reqId = LAST_REQUEST_ID.get();
        LAST_REQUEST_ID.remove();
        return reqId;
    }

    public static void clearLastRequestId() {
        LAST_REQUEST_ID.remove();
    }

    static String extractRequestId(Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isEmpty()) {
                continue;
            }
            if ("x-request-id".equalsIgnoreCase(entry.getKey())
                    || "x-obs-request-id".equalsIgnoreCase(entry.getKey())) {
                String val = entry.getValue().get(0);
                if (StringUtils.hasText(val)) {
                    return val.trim();
                }
            }
        }
        return null;
    }
}
