package com.xiaozhaios.mcp;

import com.xiaozhaios.agent.tool.ExternalToolPort;
import com.xiaozhaios.agent.tool.ToolResult;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 MCP 客户端接进 Agent 的工具执行链（{@link ExternalToolPort} 的实现）。
 *
 * <p><b>安全口径</b>：本实现<b>不</b>提供任何"内部免检"分支。即使调用来自 Agent 执行器，
 * 也必须带 {@code grantIds} 走 {@link McpClientService} 的权限网关；
 * {@code grantIds} 为空时 {@code AuthzPort} 必然拒绝（403），
 * 这正是我们想要的 fail-closed：外部工具的调用权只能由「显式授权 + 人工审批」路径获得，
 * 绝不会因为"已经在 Agent 流程里"就自动获得。</p>
 *
 * <p>为什么"任务携带的授权"也用显式参数传而不是从上下文抓：
 * 授权是<b>任务级</b>的（{@code task_run.grant_ids}），不同任务可以有不同授权范围。
 * 从线程上下文里抓会让"哪个授权被用了"变得不可审计；显式传参让审计能精确归因。</p>
 */
@Component
public class McpExternalToolAdapter implements ExternalToolPort {

    private final McpClientService clientService;

    public McpExternalToolAdapter(McpClientService clientService) {
        this.clientService = clientService;
    }

    @Override
    public boolean supports(String toolKey) {
        return com.xiaozhaios.extension.spi.ToolVisibilityPort.isExternalToolKey(toolKey);
    }

    @Override
    public ToolResult execute(String ownerId, String taskRunId, List<String> grantIds,
                              String toolKey, Map<String, Object> args) {
        if (grantIds == null || grantIds.isEmpty()) {
            throw new BizException(ErrorCode.GRANT_REQUIRED_OR_REVOKED,
                    "外部工具 " + toolKey + " 缺少授权范围（grantIds 为空），拒绝执行");
        }
        // Agent 状态机在 dispatch/审批恢复阶段已经完成「授权 + 审批核验 + 一次性消费」，
        // 这里以 approvalConsumed=true 进入，只补充外层"服务/参数/审计"闸门，
        // 不重复消费审批单（重复消费会让第二次调用永远失败）。
        McpClientService.McpCallResult result =
                clientService.callTool(ownerId, grantIds, toolKey, args, null, true);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("toolKey", result.toolKey());
        body.put("isError", result.isError());
        body.put("text", result.text());
        body.put("content", result.content());
        if (result.structuredContent() != null && !result.structuredContent().isEmpty()) {
            body.put("structuredContent", result.structuredContent());
        }
        body.put("latencyMs", result.latencyMs());

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("kind", "mcp_tool_result");
        artifact.put("toolKey", result.toolKey());
        artifact.put("isError", result.isError());
        artifact.put("taskRunId", taskRunId);
        // 外部工具的结果一律按「写操作」记账：外部副作用无法从本侧确认是否幂等，
        // 宁可让它走审批与 UNKNOWN_EFFECT 核对路径，也不谎报成只读。
        return ToolResult.written(body, artifact);
    }
}