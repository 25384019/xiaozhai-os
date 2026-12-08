package com.xiaozhaios.mcp;

import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 客户端管理接口（{@code /api/v1/mcp/**}）。
 *
 * <p>为什么需要显式的 HTTP 入口而不是"全自动"：MCP 是<b>外部系统</b>接入点，
 * 用户必须能看到"我接入了哪些服务端、这些服务端上有什么工具、我刚才那次调用发生了什么"，
 * 才有办法在出错时判断问题在本地权限、密钥、网络还是远端。因此提供：</p>
 * <ul>
 *   <li>{@code GET  /servers} —— 服务端清单（脱敏，不含密钥明文）；</li>
 *   <li>{@code POST /servers/{id}/test} —— 连接测试（真实 initialize）；</li>
 *   <li>{@code POST /servers/{id}/discover} —— 工具发现 + Schema 保存；</li>
 *   <li>{@code PATCH /servers/{id}/enabled} —— 禁用/启用开关；</li>
 *   <li>{@code GET  /tools} —— 我当前可见的 MCP 工具；</li>
 *   <li>{@code POST /tools/call} —— 受控调用（必须带 grantIds，走权限网关）。</li>
 * </ul>
 *
 * <p><b>不提供</b> "新增/编辑服务端 URL" 的写接口：URL 是最危险的外部输入
 * （SSRF 面），运行期改库外地址的能力交给配置文件由运维掌控更稳；
 * 即便将来要开，也必须强制过 {@link McpEndpointGuard}。</p>
 */
@RestController
@RequestMapping("/api/v1/mcp")
public class McpController {

    private final McpClientService clientService;
    private final McpServerRegistry serverRegistry;
    private final McpToolRegistry toolRegistry;
    private final McpProperties properties;

    public McpController(McpClientService clientService,
                         McpServerRegistry serverRegistry,
                         McpToolRegistry toolRegistry,
                         McpProperties properties) {
        this.clientService = clientService;
        this.serverRegistry = serverRegistry;
        this.toolRegistry = toolRegistry;
        this.properties = properties;
    }

    /** 服务端清单 + 全局开关状态（默认关闭会被显式呈现）。 */
    @GetMapping("/servers")
    public Map<String, Object> listServers() {
        CurrentUserContext.requireUserId();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", properties.isEnabled());
        body.put("defaultDisabled", true);
        body.put("supportedTransports", List.of(McpTransport.STREAMABLE_HTTP.name()));
        body.put("unsupportedTransports", List.of(
                Map.of("transport", McpTransport.STDIO.name(),
                        "reason", McpTransport.STDIO.description()),
                Map.of("transport", McpTransport.BROWSER_PROXY.name(),
                        "reason", McpTransport.BROWSER_PROXY.description())));
        body.put("servers", clientService.listServers());
        return body;
    }

    @PostMapping("/servers/{serverId}/test")
    public Map<String, Object> testConnection(@PathVariable String serverId) {
        String ownerId = CurrentUserContext.requireUserId();
        return clientService.testConnection(ownerId, serverId);
    }

    @PostMapping("/servers/{serverId}/discover")
    public Map<String, Object> discover(@PathVariable String serverId) {
        String ownerId = CurrentUserContext.requireUserId();
        return clientService.discover(ownerId, serverId);
    }

    /** 启停开关：请求体 {@code {"enabled": false}}。禁用后立即拒绝后续调用。 */
    @PatchMapping("/servers/{serverId}/enabled")
    public Map<String, Object> setEnabled(@PathVariable String serverId,
                                          @RequestBody(required = false) Map<String, Object> body) {
        CurrentUserContext.requireUserId();
        if (body == null || body.get("enabled") == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体需要 enabled 布尔字段");
        }
        boolean enabled = Boolean.parseBoolean(String.valueOf(body.get("enabled")));
        McpServerConfig updated = serverRegistry.setEnabled(serverId, enabled)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND,
                        "MCP 服务不存在: " + serverId));
        return serverRegistry.describe(updated);
    }

    /** 我可见的 MCP 工具（含 schema，供前端展示与调用前自查）。 */
    @GetMapping("/tools")
    public Map<String, Object> listTools() {
        String ownerId = CurrentUserContext.requireUserId();
        return toolRegistry.describe(ownerId);
    }

    /**
     * 受控调用。
     *
     * <p>请求体：{@code {"toolKey":"mcp.<sid>.<name>","arguments":{...},"grantIds":["grt_..."]}}。
     * {@code grantIds} 必须显式给出——这是"只暴露外部工具无法绕过权限网关"的实现方式：
     * 没有有效授权就 403，不存在任何内部免检通道。</p>
     */
    @PostMapping("/tools/call")
    public McpClientService.McpCallResult callTool(@RequestBody(required = false) Map<String, Object> body) {
        String ownerId = CurrentUserContext.requireUserId();
        if (body == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        Object toolKeyRaw = body.get("toolKey");
        if (toolKeyRaw == null || String.valueOf(toolKeyRaw).isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "toolKey 不能为空");
        }
        String toolKey = String.valueOf(toolKeyRaw);
        Map<String, Object> args = new LinkedHashMap<>();
        if (body.get("arguments") instanceof Map<?, ?> rawArgs) {
            rawArgs.forEach((key, value) -> args.put(String.valueOf(key), value));
        }
        List<String> grantIds = new java.util.ArrayList<>();
        if (body.get("grantIds") instanceof List<?> rawGrants) {
            for (Object item : rawGrants) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    grantIds.add(String.valueOf(item));
                }
            }
        }
        String approvalId = body.get("approvalId") == null ? null : String.valueOf(body.get("approvalId"));
        return clientService.callTool(ownerId, grantIds, toolKey, args, approvalId, false);
    }

    /**
     * 为一次 MCP 直连调用创建审批单（HIGH 风险外部调用必须走审批）。
     *
     * <p>请求体：{@code {"toolKey":"mcp.<sid>.<name>","arguments":{...}}}。
     * 返回 {@code approvalId}，由用户在既有审批页（{@code /api/v1/auth/approvals}）裁决；
     * 批准后再带该 approvalId 调用 {@code /tools/call}，审批单一次性消费。</p>
     */
    @PostMapping("/tools/approval-request")
    public Map<String, Object> requestApproval(@RequestBody(required = false) Map<String, Object> body) {
        String ownerId = CurrentUserContext.requireUserId();
        if (body == null || body.get("toolKey") == null
                || String.valueOf(body.get("toolKey")).isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "toolKey 不能为空");
        }
        Map<String, Object> args = new LinkedHashMap<>();
        if (body.get("arguments") instanceof Map<?, ?> rawArgs) {
            rawArgs.forEach((key, value) -> args.put(String.valueOf(key), value));
        }
        return clientService.requestApproval(ownerId, String.valueOf(body.get("toolKey")), args);
    }
}