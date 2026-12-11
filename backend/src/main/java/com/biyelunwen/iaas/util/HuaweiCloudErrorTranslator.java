package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.obs.services.exception.ObsException;
import org.springframework.util.StringUtils;

public final class HuaweiCloudErrorTranslator {

    public static final String CAT_OK = "OK";
    public static final String CAT_MISSING_CREDENTIALS = "MISSING_CREDENTIALS";
    public static final String CAT_AUTH_FAILED = "AUTH_FAILED";
    public static final String CAT_IAM_PERMISSION_DENIED = "IAM_PERMISSION_DENIED";
    public static final String CAT_PROJECT_REGION_MISMATCH = "PROJECT_REGION_MISMATCH";
    public static final String CAT_RATE_LIMITED = "RATE_LIMITED";
    public static final String CAT_API_ERROR = "API_ERROR";

    public record DiagnosticResult(
            String diagnosticCategory,
            String translatedMessage,
            String remediationHint
    ) {
    }

    private HuaweiCloudErrorTranslator() {
    }

    public static BusinessException translate(String actionPrefix, ServiceResponseException ex) {
        String prefix = StringUtils.hasText(actionPrefix) ? actionPrefix.trim() : "华为云接口调用失败";
        if (ex == null) {
            return new BusinessException(ErrorCode.CLOUD_API_ERROR, prefix);
        }
        DiagnosticResult diag = classifyStatus(prefix, ex.getHttpStatusCode(), ex.getErrorCode(), ex.getErrorMsg());
        return new BusinessException(ErrorCode.CLOUD_API_ERROR, diag.translatedMessage());
    }

    public static BusinessException translateObs(String actionPrefix, ObsException ex) {
        String prefix = StringUtils.hasText(actionPrefix) ? actionPrefix.trim() : "华为云 OBS 调用失败";
        if (ex == null) {
            return new BusinessException(ErrorCode.CLOUD_API_ERROR, prefix);
        }
        DiagnosticResult diag = classifyStatus(prefix, ex.getResponseCode(), ex.getErrorCode(), ex.getErrorMessage());
        return new BusinessException(ErrorCode.CLOUD_API_ERROR, diag.translatedMessage());
    }

    public static BusinessException translateJobFailure(String actionPrefix, String errorCode, String failReason) {
        String prefix = StringUtils.hasText(actionPrefix) ? actionPrefix.trim() : "华为云异步任务执行失败";
        DiagnosticResult diag = classifyStatus(prefix, 0, errorCode, failReason);
        return new BusinessException(ErrorCode.CLOUD_API_ERROR, diag.translatedMessage());
    }

    public static DiagnosticResult classifyError(Throwable ex) {
        if (ex == null) {
            return new DiagnosticResult(CAT_API_ERROR, "未知云端调用异常", "请检查后端日志排查具体原因");
        }
        if (ex instanceof ServiceResponseException sre) {
            return classifyStatus("云服务探测失败", sre.getHttpStatusCode(), sre.getErrorCode(), sre.getErrorMsg());
        }
        if (ex instanceof ObsException oe) {
            return classifyStatus("OBS 探测失败", oe.getResponseCode(), oe.getErrorCode(), oe.getErrorMessage());
        }
        String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        String lower = msg.toLowerCase();
        if (lower.contains("ak/sk") || lower.contains("projectid") || lower.contains("未配置") || lower.contains("占位符")) {
            return new DiagnosticResult(
                    CAT_MISSING_CREDENTIALS,
                    msg,
                    "请在 .env 中配置真实 HUAWEICLOUD_AK、HUAWEICLOUD_SK 与 HUAWEICLOUD_PROJECT_ID"
            );
        }
        if (lower.contains("鉴权失败") || lower.contains("signature") || lower.contains("invalidaccesskeyid") || lower.contains("apigw.0301")) {
            return new DiagnosticResult(
                    CAT_AUTH_FAILED,
                    msg,
                    "请核对 IAM 访问密钥 AK/SK 是否准确、未过期或未启用禁用状态"
            );
        }
        if (lower.contains("iam") || lower.contains("accessdenied") || lower.contains("缺少对应云服务操作权限")) {
            return new DiagnosticResult(
                    CAT_IAM_PERMISSION_DENIED,
                    msg,
                    "请在华为云 IAM 为当前子账号授予对应服务的只读/管理最小权限策略"
            );
        }
        if (lower.contains("project id") && lower.contains("region") || lower.contains("目标资源不存在")) {
            return new DiagnosticResult(
                    CAT_PROJECT_REGION_MISMATCH,
                    msg,
                    "请检查 HUAWEICLOUD_REGION 与对应区域的 Project ID 是否一致"
            );
        }
        if (lower.contains("限流") || lower.contains("throttl") || lower.contains("too many requests")) {
            return new DiagnosticResult(
                    CAT_RATE_LIMITED,
                    msg,
                    "华为云接口触发 QPS 限流，请等待数秒后重新检测"
            );
        }
        return new DiagnosticResult(
                CAT_API_ERROR,
                msg,
                "请检查服务器出网连通性、华为云 Region 终端节点及参数配置"
        );
    }

    private static DiagnosticResult classifyStatus(String prefix, int status, String code, String msg) {
        String safeCode = code != null ? code : "";
        String safeMsg = msg != null ? msg : "";
        String lowerCode = safeCode.toLowerCase();
        String lowerMsg = safeMsg.toLowerCase();

        if (status == 401
                || lowerCode.contains("apigw.0301")
                || lowerCode.contains("invalidaccesskeyid")
                || lowerCode.contains("signaturedoesnotmatch")
                || lowerMsg.contains("signature")
                || lowerMsg.contains("invalid ak")) {
            return new DiagnosticResult(
                    CAT_AUTH_FAILED,
                    prefix + "：华为云 AK/SK 鉴权失败，请检查凭证是否有效或已过期" + formatSuffix(safeCode, safeMsg),
                    "请检查 HUAWEICLOUD_AK / HUAWEICLOUD_SK 是否正确且处于启用状态"
            );
        }

        if (status == 403
                || lowerCode.contains("accessdenied")
                || lowerCode.contains("iam")
                || lowerMsg.contains("access denied")
                || lowerMsg.contains("no permission")
                || lowerMsg.contains("unauthorized")) {
            return new DiagnosticResult(
                    CAT_IAM_PERMISSION_DENIED,
                    prefix + "：当前 IAM 子账号缺少对应云服务操作权限，请在华为云 IAM 控制台补充最小权限策略"
                            + formatSuffix(safeCode, safeMsg),
                    "请在华为云 IAM 控制台为子账号授予对应服务的 ReadOnlyAccess / FullAccess 权限"
            );
        }

        if (status == 404
                || lowerCode.contains("notfound")
                || lowerCode.contains("nosuch")
                || (lowerMsg.contains("project") && lowerMsg.contains("region"))) {
            return new DiagnosticResult(
                    CAT_PROJECT_REGION_MISMATCH,
                    prefix + "：Project ID 与 Region 不匹配或云端目标资源不存在，请核对华为云项目配置"
                            + formatSuffix(safeCode, safeMsg),
                    "请在华为云控制台【我的凭证】确认目标 Region（如 cn-north-4）对应的 Project ID"
            );
        }

        if (status == 429
                || lowerCode.contains("throttl")
                || lowerCode.contains("toomanyrequests")
                || lowerMsg.contains("too many requests")
                || lowerMsg.contains("rate limit")) {
            return new DiagnosticResult(
                    CAT_RATE_LIMITED,
                    prefix + "：华为云接口触发限流，请稍后重试" + formatSuffix(safeCode, safeMsg),
                    "触发华为云 OpenAPI 限流，建议 10 秒后重试"
            );
        }

        if (status == 400
                || lowerMsg.contains("quota")
                || lowerMsg.contains("insufficient")
                || lowerMsg.contains("stock")
                || lowerMsg.contains("sold out")) {
            return new DiagnosticResult(
                    CAT_API_ERROR,
                    prefix + "（请求参数或云端配额/库存受限）："
                            + (StringUtils.hasText(safeMsg) ? safeMsg : safeCode)
                            + (StringUtils.hasText(safeCode) ? " [" + safeCode + "]" : ""),
                    "请检查请求参数、云端可用区库存或账号配额"
            );
        }

        return new DiagnosticResult(
                CAT_API_ERROR,
                prefix + formatSuffix(safeCode, safeMsg),
                "请检查网络连通性、SDK 端点或具体错误信息"
        );
    }

    private static String formatSuffix(String code, String msg) {
        if (!StringUtils.hasText(code) && !StringUtils.hasText(msg)) {
            return "";
        }
        if (StringUtils.hasText(code) && StringUtils.hasText(msg)) {
            return " [" + code + "]: " + msg;
        }
        return " (" + (StringUtils.hasText(code) ? code : msg) + ")";
    }
}
