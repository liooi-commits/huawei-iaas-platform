package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudApiLog;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.service.CloudApiLogService;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.SdkResponse;
import com.huaweicloud.sdk.core.exception.ConnectionException;
import com.huaweicloud.sdk.core.exception.RequestTimeoutException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.obs.services.exception.ObsException;
import com.obs.services.model.HeaderResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.function.Supplier;

@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class CloudCallExecutor {

    private final CloudProperties cloudProperties;
    private final IaasProperties iaasProperties;
    private final CloudApiLogService cloudApiLogService;

    public <T> T execute(String serviceName, String operation, boolean readOnly, Supplier<T> action) {
        return execute(serviceName, operation, null, readOnly, action);
    }

    public <T> T execute(String serviceName, String operation, String regionOverride, boolean readOnly, Supplier<T> action) {
        IaasProperties.CloudHttp httpProps = iaasProperties != null && iaasProperties.getCloudHttp() != null
                ? iaasProperties.getCloudHttp()
                : new IaasProperties.CloudHttp();
        int maxRetries = readOnly ? Math.max(0, httpProps.getMaxRetries()) : 0;
        long baseDelayMs = Math.max(0L, httpProps.getRetryBaseDelayMs());

        long startNs = System.nanoTime();
        String triggeredBy = resolveTriggeredBy();
        String region = resolveRegion(regionOverride);
        String cloudMode = cloudProperties != null && StringUtils.hasText(cloudProperties.getMode())
                ? cloudProperties.getMode().trim()
                : "huaweicloud";

        int attempt = 0;
        while (true) {
            HuaweiCloudHttpConfigFactory.clearLastRequestId();
            try {
                T result = action.get();
                long latencyMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
                String requestId = resolveSuccessRequestId(result);
                Integer httpStatus = resolveSuccessHttpStatus(result);
                persistLog(serviceName, operation, region, cloudMode, true,
                        httpStatus, null, HuaweiCloudErrorTranslator.CAT_OK, null,
                        requestId, attempt, latencyMs, triggeredBy);
                return result;
            } catch (RuntimeException ex) {
                String listenerReqId = HuaweiCloudHttpConfigFactory.consumeLastRequestId();
                if (attempt < maxRetries && isRetryable(ex)) {
                    attempt++;
                    sleepBackoff(baseDelayMs, attempt);
                    continue;
                }
                long latencyMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
                HuaweiCloudErrorTranslator.DiagnosticResult diag = HuaweiCloudErrorTranslator.classifyError(ex);
                Integer httpStatus = resolveErrorHttpStatus(ex);
                String errorCode = resolveErrorCode(ex);
                String requestId = resolveErrorRequestId(ex, listenerReqId);
                String rawError = StringUtils.hasText(diag.translatedMessage())
                        ? diag.translatedMessage()
                        : ex.getMessage();
                persistLog(serviceName, operation, region, cloudMode, false,
                        httpStatus, errorCode, diag.diagnosticCategory(), rawError,
                        requestId, attempt, latencyMs, triggeredBy);
                throw ex;
            } finally {
                HuaweiCloudHttpConfigFactory.clearLastRequestId();
            }
        }
    }

    public void executeVoid(String serviceName, String operation, boolean readOnly, Runnable action) {
        execute(serviceName, operation, readOnly, () -> {
            action.run();
            return null;
        });
    }

    static boolean isRetryable(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof ConnectionException || cursor instanceof RequestTimeoutException) {
                return true;
            }
            if (cursor instanceof SocketTimeoutException
                    || cursor instanceof UnknownHostException
                    || cursor instanceof IOException) {
                return true;
            }
            if (cursor instanceof ServiceResponseException sre) {
                int status = sre.getHttpStatusCode();
                return status == 429 || (status >= 500 && status <= 599);
            }
            if (cursor instanceof ObsException oe) {
                int status = oe.getResponseCode();
                if (status == 429 || (status >= 500 && status <= 599)) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private void sleepBackoff(long baseDelayMs, int attempt) {
        if (baseDelayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(baseDelayMs * attempt);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private void persistLog(String serviceName,
                            String operation,
                            String region,
                            String cloudMode,
                            boolean success,
                            Integer httpStatus,
                            String errorCode,
                            String errorCategory,
                            String errorMessage,
                            String requestId,
                            int retryCount,
                            long latencyMs,
                            String triggeredBy) {
        if (cloudApiLogService == null) {
            return;
        }
        CloudApiLog entry = new CloudApiLog();
        entry.setServiceName(StringUtils.hasText(serviceName)
                ? serviceName.trim().toUpperCase(Locale.ROOT)
                : "UNKNOWN");
        entry.setOperation(StringUtils.hasText(operation) ? operation.trim() : "unknown");
        entry.setRegion(region);
        entry.setCloudMode(cloudMode);
        entry.setSuccess(success);
        entry.setHttpStatus(httpStatus);
        entry.setErrorCode(truncate(errorCode, 64));
        entry.setErrorCategory(truncate(errorCategory, 32));
        entry.setErrorMessage(errorMessage);
        entry.setRequestId(truncate(requestId, 64));
        entry.setRetryCount(retryCount);
        entry.setLatencyMs(latencyMs);
        entry.setTriggeredBy(truncate(triggeredBy, 64));
        entry.setCreatedAt(LocalDateTime.now());
        cloudApiLogService.recordAsync(entry);
    }

    private String resolveSuccessRequestId(Object result) {
        String listenerReqId = HuaweiCloudHttpConfigFactory.consumeLastRequestId();
        if (result instanceof HeaderResponse hr && StringUtils.hasText(hr.getRequestId())) {
            return hr.getRequestId();
        }
        return listenerReqId;
    }

    private Integer resolveSuccessHttpStatus(Object result) {
        if (result instanceof SdkResponse sr && sr.getHttpStatusCode() > 0) {
            return sr.getHttpStatusCode();
        }
        if (result instanceof HeaderResponse hr && hr.getStatusCode() > 0) {
            return hr.getStatusCode();
        }
        return 200;
    }

    private Integer resolveErrorHttpStatus(Throwable ex) {
        if (ex instanceof ServiceResponseException sre && sre.getHttpStatusCode() > 0) {
            return sre.getHttpStatusCode();
        }
        if (ex instanceof ObsException oe && oe.getResponseCode() > 0) {
            return oe.getResponseCode();
        }
        return null;
    }

    private String resolveErrorCode(Throwable ex) {
        if (ex instanceof ServiceResponseException sre) {
            return sre.getErrorCode();
        }
        if (ex instanceof ObsException oe) {
            return oe.getErrorCode();
        }
        return ex.getClass().getSimpleName();
    }

    private String resolveErrorRequestId(Throwable ex, String listenerReqId) {
        if (ex instanceof ServiceResponseException sre && StringUtils.hasText(sre.getRequestId())) {
            return sre.getRequestId();
        }
        if (ex instanceof ObsException oe && StringUtils.hasText(oe.getErrorRequestId())) {
            return oe.getErrorRequestId();
        }
        return listenerReqId;
    }

    private String resolveTriggeredBy() {
        UserSession session = UserContextHolder.get();
        if (session != null && StringUtils.hasText(session.getUsername())) {
            return session.getUsername();
        }
        return "SYSTEM";
    }

    private String resolveRegion(String override) {
        if (StringUtils.hasText(override)) {
            return override.trim();
        }
        if (cloudProperties != null && cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion())) {
            return cloudProperties.getHuaweicloud().getRegion().trim();
        }
        return null;
    }

    private String truncate(String val, int maxLen) {
        if (!StringUtils.hasText(val)) {
            return val;
        }
        String trimmed = val.trim();
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }
}
