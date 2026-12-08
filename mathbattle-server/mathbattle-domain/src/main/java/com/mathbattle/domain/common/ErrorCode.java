package com.mathbattle.domain.common;

public enum ErrorCode {
    OK(0, "ok"),
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未认证或登录已过期"),
    FORBIDDEN(403, "无权限执行该操作"),
    NOT_FOUND(404, "资源不存在"),
    CONFLICT(409, "状态冲突或幂等键不一致"),
    CAPABILITY_MISMATCH(4091, "客户端输入能力不兼容当前题目"),
    GONE(410, "凭证或回执已过期"),
    RATE_LIMITED(429, "操作过于频繁，请稍后再试"),
    RECOVERING(5031, "系统正在同步恢复状态，请稍后重试"),
    INTERNAL_ERROR(500, "服务器内部错误");

    private final int code;
    private final String defaultMessage;

    ErrorCode(int code, String defaultMessage) {
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    public int code() {
        return code;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
