package com.xiaozhaios.extension.spi;

/**
 * 工具可见性判定口（由 {@code extension} 模块定义，供外部工具接入方实现）。
 *
 * <p>要解决的问题：{@code ext_tool_definition} 是<b>全局</b>表（没有 owner 列），
 * 而外部接入的工具（如 MCP）是「某个用户自己接入的服务端」发现的。
 * 如果目录层只按前缀过滤，A 接入的工具就会出现在 B 的工具目录里，
 * 既是信息泄露，也可能诱导 B 去调用 A 的外部服务。</p>
 *
 * <p>为什么接口定义在这里而不是在 {@code mcp} 包：依赖方向要保持单向。
 * {@code mcp} 依赖 {@code extension}（复用其 mapper / DTO），
 * 若接口反过来定义在 {@code mcp}，{@code extension} 就要 import {@code mcp}，
 * 两个包互相依赖，以后拆分或替换实现会很痛苦。</p>
 *
 * <p><b>fail-closed 约定</b>：调用点取不到实现（{@code ObjectProvider} 为空）时，
 * 必须把 {@code mcp.*} 工具视为<b>不可见</b>，绝不默认放行。</p>
 */
public interface ToolVisibilityPort {

    /** 外部工具键前缀。 */
    String EXTERNAL_TOOL_KEY_PREFIX = "mcp.";

    /**
     * 该工具定义是否对指定用户可见。
     *
     * @param ownerId     当前用户
     * @param toolKey     工具键（如 {@code mcp.<serverId>.<name>}）
     * @param toolVersion 工具版本
     */
    boolean visibleTo(String ownerId, String toolKey, String toolVersion);

    /** 是否属于本口管辖的外部工具键。 */
    static boolean isExternalToolKey(String toolKey) {
        return toolKey != null && toolKey.startsWith(EXTERNAL_TOOL_KEY_PREFIX);
    }
}