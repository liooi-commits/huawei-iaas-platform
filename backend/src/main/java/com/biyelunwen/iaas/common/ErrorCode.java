package com.biyelunwen.iaas.common;

import lombok.Getter;

@Getter
public enum ErrorCode {

    SUCCESS(200, "ok"),
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未登录或登录凭证已失效"),
    FORBIDDEN(403, "无权限执行该操作"),
    NOT_FOUND(404, "目标资源不存在"),
    CONFLICT(409, "资源状态冲突"),
    QUOTA_EXCEEDED(409, "超出用户资源配额限制"),
    TOO_MANY_REQUESTS(429, "请求过于频繁，请稍后重试"),
    INTERNAL_ERROR(500, "系统内部异常"),
    CLOUD_API_ERROR(502, "云服务接口调用失败");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
