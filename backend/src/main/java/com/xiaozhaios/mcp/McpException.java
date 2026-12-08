package com.xiaozhaios.mcp;

import com.xiaozhaios.kernel.exception.BizException;

/**
 * MCP 调用失败异常：携带分类，由上层映射成对外错误码。
 *
 * <p>刻意不继承 {@link com.xiaozhaios.kernel.exception.BizException}：
 * MCP 的失败点分"本地策略拒绝"与"远端失败"两类，映射口径不同，
 * 统一在 {@link McpClientService} 一处转换，避免散落各处的 500。</p>
 */
public class McpException extends RuntimeException {

    private final McpErrorKind kind;

    public McpException(McpErrorKind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public McpException(McpErrorKind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public McpErrorKind kind() {
        return kind;
    }

    /** 转成平台统一异常（保持错误码语义）。 */
    public BizException toBizException() {
        return new BizException(kind.errorCode(), getMessage());
    }
}