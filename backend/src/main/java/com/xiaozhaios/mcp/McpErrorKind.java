package com.xiaozhaios.mcp;

import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;

/**
 * MCP 调用失败的分类。
 *
 * <p>为什么要分类而不是直接抛 RuntimeException：调用方（{@link McpClientService}）
 * 需要把"远端认证失败""超时""协议错误"映射成<b>不同的</b>对外错误码，
 * 否则用户看到的永远是 500，无法判断该改密钥、该重试、还是该换服务端。</p>
 */
public enum McpErrorKind {

    /** 远端 401/403：密钥无效或权限不足。 */
    AUTH_FAILED(ErrorCode.PROVIDER_AUTH_FAILED),
    /** 远端 429：被限流。 */
    RATE_LIMITED(ErrorCode.PROVIDER_RATE_LIMITED),
    /** 请求超时。 */
    TIMEOUT(ErrorCode.PROVIDER_TIMEOUT),
    /** 远端返回非 2xx（非上面几种）。 */
    REMOTE_ERROR(ErrorCode.INTERNAL_ERROR),
    /** JSON-RPC 协议层错误（缺 result、error 字段、非法 JSON）。 */
    PROTOCOL_ERROR(ErrorCode.INTERNAL_ERROR),
    /** JSON-RPC 返回的 error 对象（业务错误，由服务端给出 code/message）。 */
    RPC_ERROR(ErrorCode.INTERNAL_ERROR),
    /** 本地安全策略拦截（地址不允许、传输不支持、服务未启用）。 */
    POLICY_BLOCKED(ErrorCode.VALIDATION_ERROR);

    private final ErrorCode errorCode;

    McpErrorKind(ErrorCode errorCode) {
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}