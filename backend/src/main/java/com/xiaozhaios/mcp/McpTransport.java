package com.xiaozhaios.mcp;

import java.util.Locale;

/**
 * MCP 传输方式枚举。
 *
 * <p><b>只实现 Streamable HTTP 一种。</b>另两种在 P0 范围内被<b>明确拒绝</b>而不是"假装支持"：</p>
 * <ul>
 *   <li>{@link #STDIO}：需要在本机拉起子进程执行任意 MCP 服务器二进制。
 *       本项目纪律明确"不得实现无限制主机命令执行"，因此 STDIO 不是"还没做"，
 *       而是<b>安全策略上不允许</b>——必须给出可读的拒绝理由，而不是抛一个神秘的 IOException。</li>
 *   <li>{@link #BROWSER_PROXY}：浏览器代理传输把调用权交给用户浏览器扩展，
 *       服务端无法复核权限、无法做审计归属，同样落在"绕过自有权限网关"的范围里。</li>
 * </ul>
 *
 * <p>调用方（控制器 / 发现服务）拿到不支持的值时必须走
 * {@link #assertSupported()}，由它抛出带明确原因的 BizException。</p>
 */
public enum McpTransport {

    /** 唯一受支持的传输：JSON-RPC 2.0 over Streamable HTTP。 */
    STREAMABLE_HTTP("受支持：JSON-RPC 2.0 over Streamable HTTP"),

    /** 不做：需要拉起本机子进程，等于无限制主机命令执行。 */
    STDIO("不支持：STDIO 传输需要拉起本机子进程执行外部程序，"
            + "等同于无限制主机命令执行，本平台安全策略禁止。请改用 Streamable HTTP 传输。"),

    /** 不做：权限与审计归属无法在服务端复核。 */
    BROWSER_PROXY("不支持：浏览器代理传输把调用权交给用户浏览器扩展，"
            + "服务端无法复核权限与审计归属，违反「所有工具调用必须经过自有权限网关」的不变量。"
            + "请改用 Streamable HTTP 传输。");

    private final String description;

    McpTransport(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    /** 当前传输方式是否被本平台允许。 */
    public boolean supported() {
        return this == STREAMABLE_HTTP;
    }

    /**
     * 不支持时抛出<b>可读</b>的校验错误。
     *
     * @throws com.xiaozhaios.kernel.exception.BizException 当前传输不受支持
     */
    public void assertSupported() {
        if (!supported()) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR,
                    "MCP 传输方式 " + name() + " " + description);
        }
    }

    /**
     * 宽松解析：接受 {@code streamable-http / streamable_http / http / sse} 等常见写法，
     * 其它值（含 stdio / browser / browser-proxy）一律解析为对应的不支持枚举，
     * 绝不做"猜一个最近似的"处理。
     */
    public static McpTransport parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return STREAMABLE_HTTP;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        return switch (normalized) {
            case "STREAMABLE_HTTP", "STREAMABLEHTTP", "HTTP", "SSE", "HTTP_STREAM" -> STREAMABLE_HTTP;
            case "STDIO", "STD_IO", "PROCESS" -> STDIO;
            case "BROWSER_PROXY", "BROWSERPROXY", "BROWSER", "EXTENSION_PUBLIC_KEY" -> BROWSER_PROXY;
            default -> throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR,
                    "未知的 MCP 传输方式: " + raw
                            + "（仅支持 STREAMABLE_HTTP；STDIO 与 BROWSER_PROXY 一律拒绝）");
        };
    }
}