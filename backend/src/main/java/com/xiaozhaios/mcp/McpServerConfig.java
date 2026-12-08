package com.xiaozhaios.mcp;

/**
 * 单个 MCP 服务端配置（进程内配置对象，不落库）。
 *
 * <p>为什么<b>不落新表</b>：本模块的可改边界里禁止改 {@code sql/schema.sql}，
 * 而 schema 变更必须由唯一 schema 写手（kb-upgrade）或主控执行。因此 P0 阶段的服务配置
 * 采用「Spring 配置 + 进程内注册表」的组合，语义明确：</p>
 * <ul>
 *   <li>冷启动来自 {@code xiaozhai.mcp.servers[*]}（见 {@link McpProperties}）；</li>
 *   <li>运行期可由 {@code /api/v1/mcp/servers} 增改（进程内，重启后回到配置文件定义）；</li>
 *   <li><b>工具 Schema 与会话日志</b>走已有权威表（{@code ext_tool_definition} 与
 *       {@code sys_audit_event}），因此发现结果与调用审计是持久、可追溯的。</li>
 * </ul>
 *
 * <p>安全字段说明：</p>
 * <ul>
 *   <li>{@code secretRefId} 只保存对 {@code sys_secret_vault} 的<b>引用</b>，明文密钥永不进入配置对象；</li>
 *   <li>{@code enabled} 默认 false（要求"默认关闭"）；</li>
 *   <li>{@code transport} 只允许 Streamable HTTP，其余在解析期就被拒绝。</li>
 * </ul>
 *
 * @param serverId   服务标识（稳定，用作工具键与授权作用域引用）
 * @param name       人类可读名称
 * @param url        Streamable HTTP 端点
 * @param secretRefId 密钥保险箱引用（可空，空表示匿名/公共端点）
 * @param transport  传输方式
 * @param enabled    是否启用（默认 false）
 * @param timeoutMs  单次请求超时毫秒
 */
public record McpServerConfig(
        String serverId,
        String name,
        String url,
        String secretRefId,
        McpTransport transport,
        boolean enabled,
        int timeoutMs
) {

    /** 默认请求超时（毫秒）。测试用的假服务器应明显小于该值。 */
    public static final int DEFAULT_TIMEOUT_MS = 15_000;

    public McpServerConfig {
        if (serverId == null || serverId.isBlank()) {
            throw new IllegalArgumentException("serverId 不能为空");
        }
        transport = transport == null ? McpTransport.STREAMABLE_HTTP : transport;
        timeoutMs = timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs;
    }

    public McpServerConfig withEnabled(boolean newEnabled) {
        return new McpServerConfig(serverId, name, url, secretRefId, transport, newEnabled, timeoutMs);
    }

    public McpServerConfig withSessionless() {
        return this;
    }

    /** 是否携带密钥引用。 */
    public boolean hasSecret() {
        return secretRefId != null && !secretRefId.isBlank();
    }
}