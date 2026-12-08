package com.xiaozhaios.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.entity.AuthApproval;
import com.xiaozhaios.agent.mapper.AuthApprovalMapper;
import com.xiaozhaios.extension.entity.ExtToolDefinition;
import com.xiaozhaios.extension.mapper.ExtToolDefinitionMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.port.in.AuthzPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP 客户端端到端测试（真实 HTTP 调 {@link FakeMcpServer}，零外网）。
 *
 * <p>覆盖验收点：initialize 连接测试、tools/list 发现与 Schema 保存、
 * tools/call 结果解析、超时、禁用开关、权限拒绝、审批闸门。
 * 所有断言都基于真实发生的网络请求计数与真实返回内容，
 * 不做「假设调用过」的断言。</p>
 */
class McpClientServiceTest {

    private static final String OWNER = "usr_alice";
    private static final String SERVER_ID = "fake";

    private FakeMcpServer server;
    private McpProperties properties;
    private McpServerRegistry serverRegistry;
    private McpToolRegistry toolRegistry;
    private ExtToolDefinitionMapper definitionMapper;
    private AuthApprovalMapper approvalMapper;
    private AuthzPort authzPort;
    private AuditPort auditPort;
    private McpClientService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        server = new FakeMcpServer();

        properties = new McpProperties();
        properties.setEnabled(true);
        properties.setAllowlist(new ArrayList<>());
        // 直连审批闸门在专门的用例里验证；其余用例聚焦权限/参数/传输语义
        properties.setRequireApproval(false);

        serverRegistry = new McpServerRegistry(properties);
        toolRegistry = new McpToolRegistry();
        McpEndpointGuard guard = new McpEndpointGuard(properties);

        ObjectProvider<com.xiaozhaios.provider.service.SecretVaultService> vaultProvider =
                mock(ObjectProvider.class);
        lenient().when(vaultProvider.getIfAvailable()).thenReturn(null);

        McpJsonRpcClient rpcClient = new McpJsonRpcClient(objectMapper, guard, vaultProvider);

        definitionMapper = mock(ExtToolDefinitionMapper.class);
        approvalMapper = mock(AuthApprovalMapper.class);
        authzPort = mock(AuthzPort.class);
        auditPort = mock(AuditPort.class);
        ObjectProvider<AuthzPort> authzProvider = mock(ObjectProvider.class);
        ObjectProvider<AuditPort> auditProvider = mock(ObjectProvider.class);
        when(authzProvider.getIfAvailable()).thenReturn(authzPort);
        when(auditProvider.getIfAvailable()).thenReturn(auditPort);
        lenient().when(definitionMapper.selectOne(any())).thenReturn(null);
        lenient().when(definitionMapper.insert(any(ExtToolDefinition.class))).thenReturn(1);
        lenient().when(approvalMapper.insert(any(AuthApproval.class))).thenReturn(1);

        service = new McpClientService(properties, serverRegistry, rpcClient, toolRegistry,
                definitionMapper, approvalMapper, objectMapper, authzProvider, auditProvider);

        serverRegistry.upsert(new McpServerConfig(SERVER_ID, "Fake MCP",
                server.url(), null, McpTransport.STREAMABLE_HTTP, true, 5_000));
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
        }
    }

    // ------------------------------------------------------------------
    // initialize / 连接测试
    // ------------------------------------------------------------------

    @Test
    @DisplayName("连接测试 initialize：真实握手，返回协议版本、服务端信息与耗时")
    void testConnectionPerformsRealInitialize() {
        Map<String, Object> outcome = service.testConnection(OWNER, SERVER_ID);

        assertEquals(Boolean.TRUE, outcome.get("ok"));
        assertEquals(McpJsonRpcClient.PROTOCOL_VERSION, outcome.get("protocolVersion"));
        assertEquals(Boolean.TRUE, outcome.get("sessionEstablished"),
                "服务端返回 Mcp-Session-Id，客户端必须识别并回报已建立会话");
        assertTrue((Long) outcome.get("latencyMs") > 0);
        assertEquals(1, server.initializeCount(), "服务端确实收到了 initialize，不是本地伪造的成功");

        @SuppressWarnings("unchecked")
        Map<String, Object> serverInfo = (Map<String, Object>) outcome.get("serverInfo");
        assertEquals("fake-mcp-server", serverInfo.get("name"));
    }

    @Test
    @DisplayName("连接测试失败：远端 401 → 明确 AUTH_FAILED，而不是笼统 500")
    void testConnectionMapsAuthFailure() {
        server.withFailStatus(401);

        BizException ex = assertThrows(BizException.class,
                () -> service.testConnection(OWNER, SERVER_ID));
        assertEquals(ErrorCode.PROVIDER_AUTH_FAILED, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("401"));

        assertTrue(capturedAudits().stream()
                        .anyMatch(cmd -> "ERROR".equals(cmd.decision()) && "AUTH_FAILED".equals(cmd.reasonCode())),
                "initialize 认证失败必须写 ERROR 审计");
    }

    @Test
    @DisplayName("连接测试失败：远端 429 → RATE_LIMITED 错误码")
    void testConnectionMapsRateLimit() {
        server.withFailStatus(429);
        BizException ex = assertThrows(BizException.class,
                () -> service.testConnection(OWNER, SERVER_ID));
        assertEquals(ErrorCode.PROVIDER_RATE_LIMITED, ex.getErrorCode());
    }

    // ------------------------------------------------------------------
    // tools/list 发现
    // ------------------------------------------------------------------

    @Test
    @DisplayName("工具发现：保存 Schema 到 ext_tool_definition，且工具只对发现的用户可见")
    void discoverToolsPersistsSchema() {
        Map<String, Object> result = service.discover(OWNER, SERVER_ID);

        assertEquals(SERVER_ID, result.get("serverId"));
        assertEquals(3, result.get("discovered"));
        assertEquals(3, result.get("persisted"));
        assertEquals(1, server.initializeCount());

        ArgumentCaptor<ExtToolDefinition> captor =
                ArgumentCaptor.forClass(ExtToolDefinition.class);
        verify(definitionMapper, atLeastOnce()).insert(captor.capture());
        ExtToolDefinition saved = captor.getAllValues().get(0);
        assertEquals("mcp.fake.search_docs", saved.getToolKey());
        assertEquals("mcp", saved.getOwnerAppKey());
        assertEquals("PLUGIN", saved.getSourceType());
        assertEquals("HIGH", saved.getRiskLevel(), "外部工具一律按 HIGH 处理");
        assertEquals("NON_IDEMPOTENT", saved.getIdempotentMode());
        assertNotNull(saved.getInputSchema());
        assertEquals("object", saved.getInputSchema().get("type"));
        assertEquals(List.of("query"), saved.getInputSchema().get("required"));
        @SuppressWarnings("unchecked")
        Map<String, Object> props = (Map<String, Object>) saved.getInputSchema().get("properties");
        assertNotNull(props, "properties 必须被完整保存，否则执行期无法做类型校验");
        assertEquals("integer", ((Map<?, ?>) props.get("limit")).get("type"));

        assertTrue(service.isToolVisible(OWNER, "mcp.fake.search_docs"));
        assertFalse(service.isToolVisible("usr_bob", "mcp.fake.search_docs"),
                "全局表存在不等于全员可见，必须按发现者隔离");
    }

    @Test
    @DisplayName("工具发现：服务端用 SSE 回包时同样能解析（两条传输分支都验证）")
    void discoverWorksOverEventStream() {
        server.withSse(true);
        Map<String, Object> result = service.discover(OWNER, SERVER_ID);
        assertEquals(3, result.get("discovered"));
    }

    @Test
    @DisplayName("工具发现：服务端分页（nextCursor）时必须翻完所有页，不能只取第一页")
    void discoverFollowsToolsListPagination() {
        server.withToolPageSize(1);
        Map<String, Object> result = service.discover(OWNER, SERVER_ID);
        assertEquals(3, result.get("discovered"), "3 个工具分 3 页返回，必须全部拿到");
        assertEquals(3, result.get("persisted"));
        assertTrue(service.isToolVisible(OWNER, "mcp.fake.search_docs"));
        assertTrue(service.isToolVisible(OWNER, "mcp.fake.ping"));
        assertTrue(service.isToolVisible(OWNER, "mcp.fake.fail_tool"),
                "最后一页的工具也必须入库，否则 Agent 永远用不了它");
    }

    // ------------------------------------------------------------------
    // tools/call
    // ------------------------------------------------------------------

    @Test
    @DisplayName("工具调用：走权限网关后真实调用，正文/结构化内容解析正确")
    void callToolAfterGrantSucceeds() {
        service.discover(OWNER, SERVER_ID);

        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", "季度报告");
        args.put("limit", 5);
        McpClientService.McpCallResult result =
                service.callTool(OWNER, List.of("grt_ext_write"), "mcp.fake.search_docs", args);

        assertEquals(1, server.toolCallCount(), "必须真的发起了 tools/call");
        assertFalse(result.isError());
        assertTrue(result.text().contains("季度报告"));
        assertEquals(2, result.content().size());
        assertEquals(2, result.structuredContent().get("hitCount"));
        assertTrue(result.resultBytes() > 0);
    }

    @Test
    @DisplayName("工具调用：权限拒绝时零出站（授权网关先行，不得绕过）")
    void callToolDeniedByAuthzNeverReachesRemote() {
        service.discover(OWNER, SERVER_ID);
        int callsBefore = server.toolCallCount();

        doThrow(new BizException(ErrorCode.GRANT_REQUIRED_OR_REVOKED))
                .when(authzPort).assertGrantActive(anyString(), any(), anyString(), anyString(),
                        anyString(), any());

        Map<String, Object> args = Map.of("query", "越权尝试");
        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_revoked"), "mcp.fake.search_docs", args));

        assertEquals(ErrorCode.GRANT_REQUIRED_OR_REVOKED, ex.getErrorCode());
        assertEquals(callsBefore, server.toolCallCount(),
                "授权失败绝不能发起远端调用，否则等于绕过权限网关产生副作用");

        assertTrue(capturedAudits().stream()
                        .anyMatch(cmd -> "DENY".equals(cmd.decision())
                                && "GRANT_REQUIRED_OR_REVOKED".equals(cmd.reasonCode())),
                "权限拒绝必须写 DENY 审计明细");
    }

    @Test
    @DisplayName("工具调用：参数类型不符时零出站，错误码 VALIDATION_ERROR 且指明字段")
    void callToolRejectsWrongArgumentType() {
        service.discover(OWNER, SERVER_ID);
        int callsBefore = server.toolCallCount();

        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", "合法");
        args.put("limit", "42");

        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_ext_write"), "mcp.fake.search_docs", args));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("limit"), "错误消息必须指明出错字段");
        assertEquals(callsBefore, server.toolCallCount(), "参数非法绝不能触网");

        assertTrue(capturedAudits().stream()
                        .anyMatch(cmd -> "DENY".equals(cmd.decision())
                                && "ARGUMENT_SCHEMA_INVALID".equals(cmd.reasonCode())),
                "参数校验拒绝必须写 DENY/ARGUMENT_SCHEMA_INVALID 审计");
    }

    @Test
    @DisplayName("工具调用：缺必填字段被拒（required 生效）")
    void callToolRejectsMissingRequired() {
        service.discover(OWNER, SERVER_ID);
        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_ext_write"), "mcp.fake.search_docs", Map.of()));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("query"));
    }

    @Test
    @DisplayName("工具调用：枚举外的值被拒（enum 生效）")
    void callToolRejectsEnumViolation() {
        service.discover(OWNER, SERVER_ID);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", "有效");
        args.put("mode", "NOT_A_MODE");
        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_ext_write"), "mcp.fake.search_docs", args));
        assertTrue(ex.getMessage().contains("enum") || ex.getMessage().contains("Enum")
                || ex.getMessage().contains("枚举"));
    }

    @Test
    @DisplayName("工具调用：远端 isError=true 作为业务结果返回（不当协议异常）")
    void callToolReturnsBusinessError() {
        service.discover(OWNER, SERVER_ID);
        McpClientService.McpCallResult result = service.callTool(
                OWNER, List.of("grt_ext_write"), "mcp.fake.fail_tool", Map.of());
        assertTrue(result.isError());
        assertTrue(result.text().contains("查无此项"));
    }

    // ------------------------------------------------------------------
    // 超时 / 禁用 / 传输
    // ------------------------------------------------------------------

    @Test
    @DisplayName("超时：远端拖过 timeoutMs → 明确 TIMEOUT，不无限等待")
    void callTimesOut() {
        serverRegistry.upsert(new McpServerConfig(SERVER_ID, "Fake MCP", server.url(), null,
                McpTransport.STREAMABLE_HTTP, true, 300));
        server.withDelayMs(2_000);

        long start = System.currentTimeMillis();
        BizException ex = assertThrows(BizException.class,
                () -> service.testConnection(OWNER, SERVER_ID));
        long elapsed = System.currentTimeMillis() - start;

        assertEquals(ErrorCode.PROVIDER_TIMEOUT, ex.getErrorCode());
        assertTrue(elapsed < 1_800, "必须在超时阈值附近返回，而不是等远端慢慢回（实际 " + elapsed + "ms）");
    }

    @Test
    @DisplayName("默认关闭：总开关未开时一律拒绝，且零出站")
    void disabledGloballyBlocksEverything() {
        properties.setEnabled(false);
        int before = server.received.size();

        BizException ex = assertThrows(BizException.class,
                () -> service.testConnection(OWNER, SERVER_ID));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("disabled") || ex.getMessage().contains("关闭"),
                "错误消息必须说明默认关闭的策略原因");
        assertEquals(before, server.received.size(), "总开关关闭时不得触网");
    }

    @Test
    @DisplayName("服务级禁用：切换 enabled=false 后立即拒绝后续调用")
    void serverLevelDisabledBlocksCalls() {
        service.discover(OWNER, SERVER_ID);
        assertTrue(serverRegistry.setEnabled(SERVER_ID, false).isPresent());

        int before = server.received.size();
        BizException ex = assertThrows(BizException.class,
                () -> service.testConnection(OWNER, SERVER_ID));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getErrorCode());
        assertEquals(before, server.received.size());
    }

    @Test
    @DisplayName("STDIO / 浏览器代理：明确拒绝并给出可读原因（不实现无限制主机命令执行）")
    void unsupportedTransportsAreRejectedWithClearReason() {
        McpTransport stdio = McpTransport.parse("STDIO");
        assertFalse(stdio.supported());
        BizException ex = assertThrows(BizException.class, stdio::assertSupported);
        assertTrue(ex.getMessage().contains("STDIO"));

        McpTransport browser = McpTransport.parse("browser-proxy");
        assertFalse(browser.supported());
        assertThrows(BizException.class, browser::assertSupported);

        McpTransport.parse("streamable-http").assertSupported();
    }

    @Test
    @DisplayName("地址守卫：只允许本机/内网，公网与云元数据地址被拒")
    void endpointGuardRejectsPublicAndMetadataAddresses() {
        McpEndpointGuard guard = new McpEndpointGuard(properties);
        assertNotNull(guard.validateAndNormalize("http://127.0.0.1:8931/mcp"));
        assertNotNull(guard.validateAndNormalize("http://localhost:8931/mcp"));
        assertThrows(BizException.class,
                () -> guard.validateAndNormalize("http://169.254.169.254/latest/meta-data"));
        assertThrows(BizException.class, () -> guard.validateAndNormalize("http://8.8.8.8/mcp"));
        assertThrows(BizException.class, () -> guard.validateAndNormalize("file:///etc/passwd"));
    }

    @Test
    @DisplayName("未发现即调用：返回 404 隐身，不触网")
    void callUnknownToolFailsClosed() {
        int before = server.received.size();
        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_ext_write"), "mcp.fake.never_discovered", Map.of()));
        assertEquals(ErrorCode.NOT_FOUND, ex.getErrorCode());
        assertEquals(before, server.received.size());
    }

    @Test
    @DisplayName("非 MCP 工具键：明确拒绝，不会被 MCP 客户端误执行")
    void nonMcpToolKeyIsRejected() {
        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_kb_write"), "kb.create_note", Map.of("title", "x")));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getErrorCode());
    }

    // ------------------------------------------------------------------
    // 审批闸门（HIGH 风险外部调用）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("直连调用：开启审批要求后，缺 approvalId → 拒绝且零出站")
    void directCallRequiresApproval() {
        service.discover(OWNER, SERVER_ID);
        properties.setRequireApproval(true);
        int callsBefore = server.toolCallCount();

        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", "需要审批的调用");
        BizException ex = assertThrows(BizException.class, () -> service.callTool(
                OWNER, List.of("grt_ext_write"), "mcp.fake.search_docs", args));

        assertEquals(ErrorCode.APPROVAL_MISMATCH, ex.getErrorCode());
        assertEquals(callsBefore, server.toolCallCount(), "没有审批单绝不能触网");
        assertTrue(capturedAudits().stream()
                        .anyMatch(cmd -> "DENY".equals(cmd.decision())
                                && "APPROVAL_REQUIRED".equals(cmd.reasonCode())),
                "缺审批必须写 DENY/APPROVAL_REQUIRED 审计");
    }

    @Test
    @DisplayName("审批单创建：写入 auth_approval(PENDING) 并带参数指纹")
    void requestApprovalCreatesPendingTicket() {
        service.discover(OWNER, SERVER_ID);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", "审批测试");

        Map<String, Object> ticket = service.requestApproval(OWNER, "mcp.fake.search_docs", args);

        assertEquals("PENDING", ticket.get("status"));
        assertNotNull(ticket.get("approvalId"));
        assertNotNull(ticket.get("canonicalParamsHash"));
        ArgumentCaptor<AuthApproval> captor = ArgumentCaptor.forClass(AuthApproval.class);
        verify(approvalMapper, atLeastOnce()).insert(captor.capture());
        AuthApproval saved = captor.getValue();
        assertEquals("mcp.fake.search_docs", saved.getActionType());
        assertEquals(SERVER_ID, saved.getTargetId());
        assertEquals("PENDING", saved.getStatus());
        assertNotNull(saved.getExpiresAt());
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private List<AuditPort.AuditCommand> capturedAudits() {
        ArgumentCaptor<AuditPort.AuditCommand> captor =
                ArgumentCaptor.forClass(AuditPort.AuditCommand.class);
        verify(auditPort, atLeastOnce()).recordEvent(captor.capture());
        return captor.getAllValues();
    }
}