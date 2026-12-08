package com.xiaozhaios.mcp;

import java.util.Map;

/**
 * 从 MCP 服务端 {@code tools/list} 发现的一个工具（只读描述）。
 *
 * <p>{@code inputSchema} 是服务端给出的 JSON Schema，会原样保存进
 * {@code ext_tool_definition.input_schema_json}，从而让 Agent Harness 的
 * 参数类型校验（{@link com.xiaozhaios.agent.tool.ToolArgumentValidator}）
 * 对 MCP 工具同样生效——不因为"工具来自外部"就跳过校验。</p>
 *
 * @param serverId    所属 MCP 服务
 * @param name        服务端内的工具名（如 {@code search_docs}）
 * @param description 服务端描述（可能为空）
 * @param inputSchema 入参 JSON Schema（可能为空对象，表示不校验具体字段）
 */
public record McpToolDescriptor(
        String serverId,
        String name,
        String description,
        Map<String, Object> inputSchema
) {

    /** 平台内的稳定工具键：{@code mcp.<serverId>.<name>}。 */
    public String toolKey() {
        return buildToolKey(serverId, name);
    }

    /**
     * 构造工具键并限制在 {@code ext_tool_definition.tool_key VARCHAR(128)} 之内。
     * serverId 与 name 都是外部输入，必须做长度保护，否则插库会因超长失败。
     */
    public static String buildToolKey(String serverId, String name) {
        String safeServer = serverId == null ? "" : serverId.trim();
        String safeName = name == null ? "" : name.trim();
        String key = "mcp." + safeServer + "." + safeName;
        if (key.length() <= 128) {
            return key;
        }
        String hash = com.xiaozhaios.kernel.util.IdGenerator.sha256Hex(key).substring(0, 12);
        String head = key.substring(0, 100);
        return head + "#" + hash;
    }
}