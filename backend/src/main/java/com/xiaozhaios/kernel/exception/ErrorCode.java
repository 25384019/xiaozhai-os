package com.xiaozhaios.kernel.exception;

import org.springframework.http.HttpStatus;

/**
 * Standard platform error codes aligned with OpenAPI ErrorResponse & P0 security invariants.
 */
public enum ErrorCode {

    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "请求参数校验失败", false),
    OUTBOUND_URL_BLOCKED(HttpStatus.BAD_REQUEST, "目标地址命中安全策略，禁止访问回环或内网地址", false),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "未登录或会话已失效，请重新登录", false),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "用户名或密码错误", false),
    FORBIDDEN(HttpStatus.FORBIDDEN, "当前操作无权执行", false),
    GRANT_REQUIRED_OR_REVOKED(HttpStatus.FORBIDDEN, "缺少有效授权或授权已被撤销", false),

    /**
     * 越权隐身（No Existence Leak）：他人私有资源或不存在资源统一返回 404。
     */
    NOT_FOUND(HttpStatus.NOT_FOUND, "资源不存在或无权访问", false),
    RESOURCE_NOT_FOUND_OR_UNAUTHORIZED(HttpStatus.NOT_FOUND, "资源不存在或无权访问", false),

    CONFLICT(HttpStatus.CONFLICT, "资源状态冲突", false),
    USERNAME_ALREADY_EXISTS(HttpStatus.CONFLICT, "用户名已存在", false),
    VERSION_CONFLICT(HttpStatus.CONFLICT, "版本冲突，请刷新最新内容后重试", false),
    APPROVAL_MISMATCH(HttpStatus.CONFLICT, "审批单指纹不匹配、已过期或已失效", false),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "幂等键冲突或请求仍在处理中", true),

    QUOTA_EXCEEDED(HttpStatus.PAYLOAD_TOO_LARGE, "文件大小或工作区配额超出上限", false),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试", true),

    PROVIDER_AUTH_FAILED(HttpStatus.BAD_GATEWAY, "模型供应商认证失败（401），请检查凭据", false),
    PROVIDER_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "模型供应商触发限流（429），请稍后重试", true),
    PROVIDER_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "模型供应商响应超时", true),
    PROVIDER_STREAM_INTERRUPTED(HttpStatus.BAD_GATEWAY, "模型流式输出异常中断", true),
    /** 供应商不可用：未配置客户端、调用失败等；可切换模型后重试。 */
    PROVIDER_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "模型供应商不可用，请检查配置或切换模型后重试", true),

    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "服务内部异常，请凭 TraceId 排查", true);

    private final HttpStatus httpStatus;
    private final String defaultMessage;
    private final boolean retryable;

    ErrorCode(HttpStatus httpStatus, String defaultMessage, boolean retryable) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
        this.retryable = retryable;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
