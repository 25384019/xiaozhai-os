package com.xiaozhaios.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaozhaios.agent.tool.ToolArgumentValidator;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.entity.ExtToolDefinition;
import com.xiaozhaios.extension.mapper.ExtToolDefinitionMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.port.in.AuthzPort;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 受控 MCP 客户端服务：连接测试、工具发现（含 Schema 保存）、受控调用、调用审计。
 *
 * <p><b>核心安全不变量（不许绕过）</b>：</p>
 * <ol>
 *   <li><b>默认关闭</b>：总开关 {@code xiaozhai.mcp.enabled} 与服务端级 {@code enabled}
 *       必须<b>同时</b>为真，否则一律拒绝，不触网不写库；</li>
 *   <li><b>权限网关先行</b>：调用 {@code tools/call} 之前必须过
 *       {@link AuthzPort#assertGrantActive}（资源域 {@code EXTENSION}，动作 {@code WRITE}），
 *       授权缺失直接 403，<b>绝不</b>因为"MCP 是外部系统"就跳过；</li>
 *   <li><b>参数类型校验</b>：复用 {@link ToolArgumentValidator}，
 *       MCP 工具与内置工具同一套 schema 校验口径；</li>
 *   <li><b>审计落地</b>：ALLOW / DENY / ERROR 三态都写 {@link AuditPort}，
 *       meta 只放 sanitized 摘要（参数哈希、字节数、工具名），<b>不放参数原文</b>；</li>
 *   <li><b>传输受限</b>：STDIO 与 BROWSER_PROXY 在 {@link McpTransport#assertSupported()} 拒绝；</li>
 *   <li><b>地址受限</b>：{@link McpEndpointGuard} 只放行本机/内网。</li>
 * </ol>
 *
 * <p>调用日志的去向：本模块不新建"调用日志表"（禁止改 schema）。
 * 调用记录写入<b>已有</b>的 {@code sys_audit_event}（全平台统一审计流），
 * 这样"谁在什么时候调用了哪个 MCP 工具、结果如何"和审计页完全一致，不需要第二套查询。</p>
 */
@Service
public class McpClientService {

    private static final Logger log = LoggerFactory.getLogger(McpClientService.class);

    /** MCP 工具在授权体系里的资源域：复用既有枚举 EXTENSION。 */
    public static final String RESOURCE_DOMAIN = "EXTENSION";

    /** MCP 工具视为写操作（外部副作用不可控），必须 WRITE 授权。 */
    public static final String ACTION_SCOPE = "WRITE";

    private static final int AUDIT_FIELD_MAX = 64;
    private static final int AUDIT_TARGET_MAX = 128;
    /** tools/list 翻页上限：防服务端一直返回新 cursor 造成无限循环。 */
    private static final int MAX_TOOLS_LIST_PAGES = 50;

    private final McpProperties properties;
    private final McpServerRegistry serverRegistry;
    private final McpJsonRpcClient rpcClient;
    private final McpToolRegistry toolRegistry;
    private final ExtToolDefinitionMapper definitionMapper;
    /** 审批单写入：与 Agent 状态机共用同一张 auth_approval 表（不新建表、口径一致）。 */
    private final com.xiaozhaios.agent.mapper.AuthApprovalMapper approvalMapper;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<AuthzPort> authzPortProvider;
    private final ObjectProvider<AuditPort> auditPortProvider;

    public McpClientService(McpProperties properties,
                            McpServerRegistry serverRegistry,
                            McpJsonRpcClient rpcClient,
                            McpToolRegistry toolRegistry,
                            ExtToolDefinitionMapper definitionMapper,
                            com.xiaozhaios.agent.mapper.AuthApprovalMapper approvalMapper,
                            ObjectMapper objectMapper,
                            ObjectProvider<AuthzPort> authzPortProvider,
                            ObjectProvider<AuditPort> auditPortProvider) {
        this.properties = properties;
        this.serverRegistry = serverRegistry;
        this.rpcClient = rpcClient;
        this.toolRegistry = toolRegistry;
        this.definitionMapper = definitionMapper;
        this.approvalMapper = approvalMapper;
        this.objectMapper = objectMapper;
        this.authzPortProvider = authzPortProvider;
        this.auditPortProvider = auditPortProvider;
    }

    // ==================================================================
    // 配置视图（脱敏）
    // ==================================================================

    /** 当前用户可见的服务端配置（已脱敏：不返回 URL 里的凭据、不返回密钥明文）。 */
    public List<Map<String, Object>> listServers() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (McpServerConfig config : serverRegistry.list()) {
            Map<String, Object> view = serverRegistry.describe(config);
            view.put("globallyEnabled", properties.isEnabled());
            items.add(view);
        }
        return items;
    }

    /**
     * 连接测试：真实发起 {@code initialize}，返回服务端能力与耗时。
     *
     * <p>这是"连接测试 initialize"验收点的落地：它<b>真的</b>发一次请求，
     * 而不是返回"配置看起来没问题"。失败会带上明确分类（认证失败/超时/协议错误）。</p>
     */
    public Map<String, Object> testConnection(String ownerId, String serverId) {
        McpServerConfig config = requireUsableServer(serverId);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("serverId", config.serverId());
        try {
            InitializeOutcome outcome = initialize(ownerId, config);
            view.put("ok", true);
            view.put("protocolVersion", outcome.protocolVersion());
            view.put("serverInfo", outcome.serverInfo());
            view.put("capabilities", outcome.capabilities());
            view.put("latencyMs", outcome.latencyMs());
            view.put("sessionEstablished", outcome.sessionId() != null && !outcome.sessionId().isBlank());
            audit(ownerId, config.serverId(), "mcp.initialize", "ALLOW", null,
                    Map.of("latencyMs", outcome.latencyMs(),
                            "protocolVersion", safe(outcome.protocolVersion(), 32)));
            return view;
        } catch (McpException ex) {
            view.put("ok", false);
            view.put("errorKind", ex.kind().name());
            view.put("errorMessage", ex.getMessage());
            audit(ownerId, config.serverId(), "mcp.initialize", "ERROR", ex.kind().name(),
                    Map.of("errorKind", ex.kind().name()));
            throw ex.toBizException();
        }
    }

    /**
     * 工具发现：{@code initialize → notifications/initialized → tools/list}，
     * 并把每个工具的 Schema 保存到 {@code ext_tool_definition}（全局定义，幂等 upsert）。
     *
     * <p>为什么 Schema 要落库而不是只放内存：Agent 规划器要读 {@code inputSchema}
     * 才能生成合法的工具调用，执行期参数校验也要用同一份 schema。放内存的话
     * 进程重启后 Agent 就"失忆"，无法调用已发现的 MCP 工具。</p>
     */
    public Map<String, Object> discover(String ownerId, String serverId) {
        McpServerConfig config = requireUsableServer(serverId);
        try {
            InitializeOutcome init = initialize(ownerId, config);
            String sessionId = init.sessionId();

            List<McpToolDescriptor> descriptors = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            Map<String, JsonNode> seenTools = new LinkedHashMap<>();
            String cursor = null;
            int pages = 0;
            // MCP 的 tools/list 是分页接口：只取第一页会漏掉服务端后几页的工具，
            // 那些工具永远不会入库，Agent 也就永远调不到。按 nextCursor 翻到没有为止。
            while (pages < MAX_TOOLS_LIST_PAGES) {
                pages++;
                ObjectNode listParams = objectMapper.createObjectNode();
                if (cursor != null && !cursor.isBlank()) {
                    listParams.put("cursor", cursor);
                }
                JsonNode listResult = rpcClient.call(ownerId, config, "tools/list",
                        listParams, sessionId).result();
                JsonNode toolsNode = listResult.path("tools");
                if (!toolsNode.isArray()) {
                    throw new McpException(McpErrorKind.PROTOCOL_ERROR,
                            "tools/list 响应缺少 tools 数组");
                }
                for (JsonNode toolNode : toolsNode) {
                    String name = toolNode.path("name").asText("");
                    if (name.isBlank()) {
                        continue;
                    }
                    if (seenTools.containsKey(name)) {
                        // 服务端翻页期间数据变化可能重复返回同一个工具；按名称去重，避免重复定义
                        continue;
                    }
                    seenTools.put(name, toolNode);
                    if (name.length() > 100) {
                        // 超长工具名会撑爆 tool_key(128) 与 UI；宁可跳过并登记，不静默截断成重名
                        skipped.add(name.substring(0, 40) + "...(名称过长)");
                        continue;
                    }
                    Map<String, Object> schema = readSchema(toolNode.path("inputSchema"));
                    descriptors.add(new McpToolDescriptor(config.serverId(), name,
                            toolNode.path("description").asText(""), schema));
                }
                String next = listResult.path("nextCursor").asText("");
                if (next.isBlank() || next.equals(cursor)) {
                    break;
                }
                cursor = next;
            }

            int persisted = persistDefinitions(config.serverId(), descriptors);
            toolRegistry.recordDiscovery(ownerId, config.serverId(), descriptors);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("serverId", config.serverId());
            body.put("protocolVersion", init.protocolVersion());
            body.put("discovered", descriptors.size());
            body.put("persisted", persisted);
            body.put("pages", pages);
            body.put("skipped", skipped);
            body.put("tools", descriptors.stream().map(this::describeTool).toList());
            audit(ownerId, config.serverId(), "mcp.tools.discover", "ALLOW", null,
                    Map.of("discovered", descriptors.size(), "persisted", persisted,
                            "skipped", skipped.size()));
            return body;
        } catch (McpException ex) {
            audit(ownerId, config.serverId(), "mcp.tools.discover", "ERROR", ex.kind().name(),
                    Map.of("errorKind", ex.kind().name()));
            throw ex.toBizException();
        }
    }

    /**
     * 受控工具调用：授权 → 审批 → 参数校验 → JSON-RPC {@code tools/call} → 结果解析 → 审计。
     *
     * @param grantIds 调用方持有的授权 ID（Agent 任务来自 {@code task_run.grant_ids}；
     *                 手动调试需显式传，<b>不提供"内部免检"后门</b>）
     */
    public McpCallResult callTool(String ownerId, List<String> grantIds, String toolKey,
                                  Map<String, Object> args) {
        return callTool(ownerId, grantIds, toolKey, args, null, false);
    }

    /**
     * 受控工具调用（带审批单）。
     *
     * @param approvalId       审批单 ID；为空的语义取决于 {@code approvalConsumed}
     * @param approvalConsumed true 表示调用方（Agent 状态机）已在更早阶段完成
     *                         「审批核验 + 一次性消费」，本层只补充"授权 + 参数 + 审计"；
     *                         false 表示这是 REST 直连调用，必须在这里完成审批消费
     */
    public McpCallResult callTool(String ownerId, List<String> grantIds, String toolKey,
                                  Map<String, Object> args, String approvalId,
                                  boolean approvalConsumed) {
        long startMs = System.currentTimeMillis();
        McpToolDescriptor descriptor = resolveDescriptor(ownerId, toolKey);
        McpServerConfig config = requireUsableServer(descriptor.serverId());

        // ---- 1) 权限网关（绝不绕过）----
        ToolDefinitionView definition = toDefinitionView(descriptor);
        try {
            assertGrant(ownerId, grantIds, definition, args);
        } catch (BizException ex) {
            audit(ownerId, config.serverId(), auditAction(toolKey), "DENY", ex.getErrorCode().name(),
                    Map.of("toolKey", safe(toolKey, AUDIT_FIELD_MAX),
                            "reason", safe(ex.getMessage(), 120)));
            throw ex;
        }

        // ---- 2) 审批闸门（HIGH 风险外部工具）----
        if (!approvalConsumed && properties.isRequireApproval()) {
            try {
                if (approvalId == null || approvalId.isBlank()) {
                    throw new BizException(ErrorCode.APPROVAL_MISMATCH,
                            "MCP 工具 " + toolKey + " 属 HIGH 风险外部调用，必须提供已批准的审批单"
                                    + "（先调用 /api/v1/mcp/tools/approval-request 创建，再由用户批准）");
                }
                String fingerprint = com.xiaozhaios.agent.support.ApprovalFingerprint.compute(
                        objectMapper, toolKey, config.serverId(), null, args == null ? Map.of() : args);
                authz().verifyAndConsumeApproval(ownerId, approvalId, toolKey,
                        config.serverId(), null, fingerprint);
            } catch (BizException ex) {
                audit(ownerId, config.serverId(), auditAction(toolKey), "DENY", "APPROVAL_REQUIRED",
                        Map.of("toolKey", safe(toolKey, AUDIT_FIELD_MAX),
                                "reason", safe(ex.getMessage(), 160)));
                throw ex;
            }
        }

        // ---- 3) 参数类型校验（与内置工具同一口径）----
        try {
            ToolArgumentValidator.validate(toolKey, descriptor.inputSchema(), args);
        } catch (BizException ex) {
            audit(ownerId, config.serverId(), auditAction(toolKey), "DENY",
                    "ARGUMENT_SCHEMA_INVALID",
                    Map.of("toolKey", safe(toolKey, AUDIT_FIELD_MAX),
                            "reason", safe(ex.getMessage(), 160)));
            throw ex;
        }

        // ---- 4) 真实调用 ----
        try {
            InitializeOutcome init = initialize(ownerId, config);
            ObjectNode params = objectMapper.createObjectNode();
            params.put("name", descriptor.name());
            params.set("arguments", objectMapper.valueToTree(args == null ? Map.of() : args));
            McpJsonRpcClient.RpcResult rpc = rpcClient.call(ownerId, config, "tools/call",
                    params, init.sessionId());

            JsonNode result = rpc.result();
            McpCallResult parsed = parseToolResult(toolKey, result, rpc.latencyMs(),
                    System.currentTimeMillis() - startMs);

            audit(ownerId, config.serverId(), auditAction(toolKey), "ALLOW", null,
                    Map.of("toolKey", safe(toolKey, AUDIT_FIELD_MAX),
                            "argsHash", IdGenerator.sha256Hex(canonicalArgs(args)),
                            "resultBytes", parsed.resultBytes(),
                            "isError", parsed.isError(),
                            "latencyMs", parsed.latencyMs()));
            return parsed;
        } catch (McpException ex) {
            audit(ownerId, config.serverId(), auditAction(toolKey), "ERROR", ex.kind().name(),
                    Map.of("toolKey", safe(toolKey, AUDIT_FIELD_MAX),
                            "errorKind", ex.kind().name(),
                            "reason", safe(ex.getMessage(), 160)));
            throw ex.toBizException();
        }
    }

    /**
     * 为一次 MCP 直连调用创建审批单（PENDING），返回值交给用户在审批页裁决。
     *
     * <p>为什么需要这一步：MCP 工具是外部副作用，按 HIGH 风险处理；
     * "用户点过一次调用"不等于"用户批准了这次具体参数"。
     * 审批单里带参数的 canonical 指纹，批准后只能按<b>同一组参数</b>消费一次。</p>
     */
    public Map<String, Object> requestApproval(String ownerId, String toolKey,
                                               Map<String, Object> args) {
        McpToolDescriptor descriptor = resolveDescriptor(ownerId, toolKey);
        McpServerConfig config = requireUsableServer(descriptor.serverId());

        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        String fingerprint = com.xiaozhaios.agent.support.ApprovalFingerprint.compute(
                objectMapper, toolKey, config.serverId(), null, safeArgs);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        com.xiaozhaios.agent.entity.AuthApproval approval = new com.xiaozhaios.agent.entity.AuthApproval();
        approval.setApprovalId(IdGenerator.nextId("apr_"));
        approval.setOwnerId(ownerId);
        approval.setTaskRunId(null);
        approval.setStepId(null);
        approval.setActionType(toolKey);
        approval.setTargetId(config.serverId());
        approval.setTargetVersion(null);
        approval.setDestination(null);
        approval.setCanonicalParamsHash(fingerprint);
        approval.setImpactSummary("将调用外部 MCP 工具 " + toolKey + "（服务端 " + config.serverId()
                + "），参数指纹 " + fingerprint.substring(0, 12) + "。批准后仅可执行一次，拒绝则不会产生任何外部调用。");
        approval.setStatus("PENDING");
        approval.setExpiresAt(now.plusMinutes(15));
        approval.setCreatedAt(now);
        approval.setUpdatedAt(now);
        approvalMapper.insert(approval);

        audit(ownerId, config.serverId(), "mcp.approval.request", "ALLOW", null,
                Map.of("toolKey", safe(toolKey, AUDIT_FIELD_MAX),
                        "approvalId", approval.getApprovalId()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("approvalId", approval.getApprovalId());
        body.put("toolKey", toolKey);
        body.put("serverId", config.serverId());
        body.put("canonicalParamsHash", fingerprint);
        body.put("expiresAt", approval.getExpiresAt());
        body.put("status", approval.getStatus());
        return body;
    }

    private AuthzPort authz() {
        AuthzPort port = authzPortProvider.getIfAvailable();
        if (port == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "授权模块未就绪（AuthzPort 未注册），拒绝执行 MCP 工具调用");
        }
        return port;
    }

    // ==================================================================
    // initialize
    // ==================================================================

    record InitializeOutcome(String protocolVersion, Map<String, Object> serverInfo,
                             Map<String, Object> capabilities, String sessionId, long latencyMs) {
    }

    private InitializeOutcome initialize(String ownerId, McpServerConfig config) {
        ObjectNode params = objectMapper.createObjectNode();
        params.put("protocolVersion", McpJsonRpcClient.PROTOCOL_VERSION);
        params.set("capabilities", objectMapper.createObjectNode());
        ObjectNode clientInfo = objectMapper.createObjectNode();
        clientInfo.put("name", "xiaozhaios-mcp-client");
        clientInfo.put("version", "0.1.0");
        params.set("clientInfo", clientInfo);

        McpJsonRpcClient.RpcResult rpc = rpcClient.call(ownerId, config, "initialize", params, null);
        JsonNode result = rpc.result();
        String protocolVersion = result.path("protocolVersion").asText("");
        Map<String, Object> serverInfo = toMap(result.path("serverInfo"));
        Map<String, Object> capabilities = toMap(result.path("capabilities"));

        // 通知服务端初始化完成（失败不阻断：有些服务端不要求）
        rpcClient.notify(ownerId, config, "notifications/initialized",
                objectMapper.createObjectNode(), rpc.sessionId());

        return new InitializeOutcome(protocolVersion, serverInfo, capabilities,
                rpc.sessionId(), rpc.latencyMs());
    }

    // ==================================================================
    // 结果解析
    // ==================================================================

    /** 解析后的 MCP 工具调用结果。 */
    public record McpCallResult(
            String toolKey,
            boolean isError,
            String text,
            List<Map<String, Object>> content,
            Map<String, Object> structuredContent,
            int resultBytes,
            long latencyMs
    ) {
    }

    /**
     * 解析 {@code tools/call} 的 result。
     *
     * <p>MCP 约定：{@code content} 是内容块数组（text/image/resource），
     * {@code isError=true} 表示<b>工具内部</b>失败但仍返回了结果（不是协议错误）。
     * 这里把两种都解析出来交给调用方判断，而不是把 isError 当异常抛——
     * 工具的业务失败（例如"没找到文档"）是正常返回值。</p>
     */
    private McpCallResult parseToolResult(String toolKey, JsonNode result, long rpcLatencyMs,
                                          long totalLatencyMs) {
        boolean isError = result.path("isError").asBoolean(false);
        List<Map<String, Object>> content = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        JsonNode contentNode = result.path("content");
        if (contentNode.isArray()) {
            for (JsonNode block : contentNode) {
                Map<String, Object> item = toMap(block);
                content.add(item);
                if ("text".equals(block.path("type").asText(""))) {
                    String blockText = block.path("text").asText("");
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(blockText);
                }
            }
        }
        Map<String, Object> structured = toMap(result.path("structuredContent"));
        String textValue = text.toString();
        return new McpCallResult(toolKey, isError, textValue, content, structured,
                textValue.getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                rpcLatencyMs > 0 ? rpcLatencyMs : totalLatencyMs);
    }

    // ==================================================================
    // Schema 持久化
    // ==================================================================

    /**
     * 把发现结果写入 {@code ext_tool_definition}（幂等：按 {@code tool_key + tool_version} upsert）。
     *
     * @return 实际写入/更新的条数
     */
    private int persistDefinitions(String serverId, List<McpToolDescriptor> descriptors) {
        int written = 0;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (McpToolDescriptor descriptor : descriptors) {
            String toolKey = descriptor.toolKey();
            String version = McpToolRegistry.SCHEMA_VERSION;
            ExtToolDefinition definition = definitionMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ExtToolDefinition>()
                            .eq(ExtToolDefinition::getToolKey, toolKey)
                            .eq(ExtToolDefinition::getToolVersion, version)
                            .last("LIMIT 1"));
            Map<String, Object> inputSchema = descriptor.inputSchema() == null
                    ? Map.of("type", "object") : descriptor.inputSchema();
            Map<String, Object> outputSchema = Map.of("type", "object");
            if (definition == null) {
                definition = new ExtToolDefinition();
                definition.setToolId(IdGenerator.nextId("tol_"));
                definition.setToolKey(toolKey);
                definition.setToolVersion(version);
                definition.setOwnerAppKey("mcp");
                definition.setSourceType("PLUGIN");
                // 外部工具一律按 HIGH 处理：需要人工审批，绝不因"来源是 MCP"就降低风险
                definition.setRiskLevel("HIGH");
                definition.setInputSchema(inputSchema);
                definition.setOutputSchema(outputSchema);
                definition.setIdempotentMode("NON_IDEMPOTENT");
                definition.setRateLimitPerMin(30);
                definition.setStatus("ACTIVE");
                definition.setCreatedAt(now);
                definition.setUpdatedAt(now);
                definitionMapper.insert(definition);
            } else {
                definition.setInputSchema(inputSchema);
                definition.setOutputSchema(outputSchema);
                definition.setOwnerAppKey("mcp");
                definition.setSourceType("PLUGIN");
                definition.setRiskLevel("HIGH");
                definition.setIdempotentMode("NON_IDEMPOTENT");
                definition.setStatus("ACTIVE");
                definition.setUpdatedAt(now);
                definitionMapper.updateById(definition);
            }
            written++;
        }
        return written;
    }

    // ==================================================================
    // 内部工具
    // ==================================================================

    private McpServerConfig requireUsableServer(String serverId) {
        McpServerConfig config = serverRegistry.find(serverId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "MCP 服务不存在: " + serverId));
        config.transport().assertSupported();
        if (!properties.isEnabled()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "MCP 客户端总开关未开启（xiaozhai.mcp.enabled=false），默认关闭。"
                            + "请由管理员显式启用后再使用。");
        }
        if (!config.enabled()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "MCP 服务 " + config.serverId() + " 处于禁用状态，请先启用。");
        }
        if (config.url() == null || config.url().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "MCP 服务 " + config.serverId() + " 未配置 URL。");
        }
        return config;
    }

    private McpToolDescriptor resolveDescriptor(String ownerId, String toolKey) {
        skipIfNotMcp(toolKey);
        return toolRegistry.findByToolKey(ownerId, toolKey)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND,
                        "MCP 工具未发现或对当前用户不可见: " + toolKey
                                + "（请先调用 tools/discover）"));
    }

    /** 非 mcp.* 工具键应走内置执行器，这里明确拒绝，避免误路由。 */
    private static void skipIfNotMcp(String toolKey) {
        if (!com.xiaozhaios.extension.spi.ToolVisibilityPort.isExternalToolKey(toolKey)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "非 MCP 工具键，不应由 MCP 客户端执行: " + toolKey);
        }
    }

    /** 授权校验：与 Agent 执行器同口径（域 EXTENSION、动作 WRITE、作用域 = serverId）。 */
    private void assertGrant(String ownerId, List<String> grantIds,
                             ToolDefinitionView definition, Map<String, Object> args) {
        AuthzPort port = authzPortProvider.getIfAvailable();
        if (port == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "授权模块未就绪（AuthzPort 未注册），拒绝执行 MCP 工具调用");
        }
        String scopeRef = definition.resourceDomain().equals(RESOURCE_DOMAIN)
                ? serverIdOf(definition.toolKey()) : "*";
        port.assertGrantActive(ownerId, grantIds, RESOURCE_DOMAIN, scopeRef, ACTION_SCOPE, null);
    }

    private static String serverIdOf(String toolKey) {
        // mcp.<serverId>.<name> → 取第二段；工具键可能被截断加哈希，此时退化 *
        String[] parts = toolKey == null ? new String[0] : toolKey.split("\\.");
        if (parts.length >= 2 && !parts[1].contains("#")) {
            return parts[1];
        }
        return "*";
    }

    /** 构造与内置工具一致的视图，让风险/审批判定复用同一套逻辑。 */
    private ToolDefinitionView toDefinitionView(McpToolDescriptor descriptor) {
        return new ToolDefinitionView(descriptor.toolKey(), McpToolRegistry.SCHEMA_VERSION,
                "mcp", "HIGH", "NON_IDEMPOTENT", descriptor.inputSchema(), Map.of());
    }

    private Map<String, Object> describeTool(McpToolDescriptor tool) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("toolKey", tool.toolKey());
        item.put("name", tool.name());
        item.put("description", tool.description());
        item.put("inputSchema", tool.inputSchema());
        item.put("riskLevel", "HIGH");
        return item;
    }

    /** 参数 canonical 化后取哈希：审计里可复核对账，同时不泄露原文。 */
    private String canonicalArgs(Map<String, Object> args) {
        try {
            Map<String, Object> sorted = new java.util.TreeMap<>(args == null ? Map.of() : args);
            return objectMapper.writeValueAsString(sorted);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private void audit(String ownerId, String serverId, String action, String decision,
                       String reasonCode, Map<String, Object> meta) {
        AuditPort port = auditPortProvider.getIfAvailable();
        if (port == null) {
            return;
        }
        try {
            port.recordEvent(new AuditPort.AuditCommand(
                    ownerId, "AGENT", "mcp-client", "mcp",
                    safe(action, AUDIT_FIELD_MAX), "mcp_server", safe(serverId, AUDIT_TARGET_MAX),
                    decision, safe(reasonCode, AUDIT_FIELD_MAX),
                    meta == null ? Map.of() : new LinkedHashMap<>(meta), null, null));
        } catch (RuntimeException ex) {
            log.error("MCP 审计写入失败 server={} action={} decision={}",
                    serverId, action, decision, ex);
        }
    }

    private static String auditAction(String toolKey) {
        return safe("mcp.tool.call:" + (toolKey == null ? "?" : toolKey), AUDIT_FIELD_MAX);
    }

    private static String safe(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return Map.of();
        }
        return objectMapper.convertValue(node, Map.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readSchema(JsonNode schemaNode) {
        if (schemaNode == null || schemaNode.isMissingNode() || schemaNode.isNull() || !schemaNode.isObject()) {
            return Map.of("type", "object");
        }
        Map<String, Object> schema = objectMapper.convertValue(schemaNode, Map.class);
        return schema == null ? Map.of("type", "object") : schema;
    }

    /** 供 Agent 执行器查询：该 MCP 工具是否对用户可见（不触网）。 */
    public boolean isToolVisible(String ownerId, String toolKey) {
        return toolRegistry.visibleTo(ownerId, toolKey, McpToolRegistry.SCHEMA_VERSION);
    }
}