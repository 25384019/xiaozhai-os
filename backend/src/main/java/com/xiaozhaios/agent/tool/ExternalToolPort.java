package com.xiaozhaios.agent.tool;

import java.util.Map;

/**
 * 外部工具执行端口（由 {@code mcp} 模块实现）。
 *
 * <p>为什么要在 {@code agent} 包里定义接口而不是直接 import {@code mcp}：
 * {@code mcp} 模块已经依赖 {@code agent.tool.ToolArgumentValidator}（复用同一套 schema 校验）。
 * 若 {@code agent} 再反向 import {@code mcp}，两个包就互相依赖，形成环。
 * 这里用「端口 + 可选实现」把依赖方向固定为 <b>mcp → agent</b> 单向。</p>
 *
 * <p><b>装配语义</b>：实现方是可选的（{@code ObjectProvider}）。取不到实现时，
 * 所有外部工具键一律按<b>未注册工具</b>处理（fail-closed），
 * 不会因为"MCP 模块没起来"就静默跳过安全校验去执行别的东西。</p>
 *
 * <p><b>不变量</b>：实现方在执行前必须自行完成权限网关、参数校验与审计；
 * 本端口只负责"路由到正确的外部实现"，<b>不</b>提供任何免检通道。</p>
 */
public interface ExternalToolPort {

    /** 本端口是否负责该工具键。 */
    boolean supports(String toolKey);

    /**
     * 执行外部工具调用。
     *
     * @param ownerId      归属用户（实现方必须据此复核权限与可见性）
     * @param taskRunId    关联任务（用于审计归属）
     * @param grantIds     任务持有的授权 ID（实现方必须据此过授权网关）
     * @param toolKey      工具键
     * @param args         已通过 JSON-Schema 校验的参数
     * @return 统一结果体（写入类需带 artifact）
     */
    ToolResult execute(String ownerId, String taskRunId, java.util.List<String> grantIds,
                       String toolKey, Map<String, Object> args);
}