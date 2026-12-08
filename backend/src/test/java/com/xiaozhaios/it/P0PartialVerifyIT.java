package com.xiaozhaios.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.service.AgentRuntimeService;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P0 「因无法构造场景而判 PARTIAL」条目的真实实测证据（独立 schema + 假服务 + 独立运行期）。
 *
 * <p>覆盖：AC-PROV-002 / AC-PROV-004 / AC-CHAT-002 / AC-MEM-005 / AC-AGENT-004 / AC-AGENT-005 / AC-AGENT-006。</p>
 *
 * <p><b>默认整类跳过</b>（{@code @EnabledIfSystemProperty xiaozhai.it.p0verify=true}），
 * 因此常规 {@code mvn test} 不受影响。运行方式：</p>
 * <pre>
 * mvn -o -Dtest=P0PartialVerifyIT -Dxiaozhai.it.p0verify=true test
 * </pre>
 * 依赖独立 schema {@code xiaozhaios_p0v2}（从 sql/schema.sql 改写库名导入），不写共享库 xiaozhaios。
 */
@EnabledIfSystemProperty(named = "xiaozhai.it.p0verify", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_p0v2"
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"
                + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                + "&useSSL=false&allowPublicKeyRetrieval=true",
        // 停掉后台调度器：本类用真实的 AgentRuntimeService.execute(...) 显式驱动状态机，保证可重复
        "xiaozhai.task.scan-interval-ms=3600000",
        "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.task.plan-steps-injection-enabled=true",
        // SSRF 放行本地假服务；探测请求超时压到 1s，便于构造 TIMEOUT。
        // 注意：M-2 收尾后 allowlist 命中仍需地址校验，回环地址必须用「private:」前缀显式声明私网白名单，
        // 单写 127.0.0.1 会被 OutboundUrlValidator 拒绝（供应商创建 400）。故此处用 private:127.0.0.1，
        // 语义仍是「显式允许本机假服务」，不放宽任何断言。
        "xiaozhai.security.outbound.allowlist=private:127.0.0.1",
        "xiaozhai.security.outbound.connect-timeout-ms=1000",
        "xiaozhai.security.outbound.read-timeout-ms=8000",
        "xiaozhai.storage.root-dir=./target/it-p0v2-storage",
        "xiaozhai.kb.vector.enabled=false"
})
@AutoConfigureMockMvc
class P0PartialVerifyIT {

    private static final String OWNER = "usr_p0v2_it";
    private static final String USERNAME = "p0v2_it";
    private static final String TOKEN = "xz_p0v2_it_token_0000000001";
    private static final String SESSION_ID = "ses_p0v2_it";
    private static final String AUTH = "Bearer " + TOKEN;

    private static FakeOpenAiServer fakeServer;
    private static RawDropServer rawDropServer;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AgentRuntimeService agentRuntimeService;

    @BeforeAll
    static void startServers() {
        fakeServer = new FakeOpenAiServer();
        rawDropServer = new RawDropServer();
    }

    @AfterAll
    static void stopServers() {
        if (fakeServer != null) {
            fakeServer.close();
        }
        if (rawDropServer != null) {
            rawDropServer.close();
        }
    }

    @BeforeEach
    void resetIsolatedData() {
        for (String table : new String[]{
                "chat_stream_event", "chat_message", "chat_session", "mem_usage_log", "mem_entry",
                "task_event_log", "agent_step", "tool_invocation_attempt", "agent_plan",
                "agent_run", "task_run", "ws_notification", "ai_provider_config", "ai_model_usage",
                "kb_document", "kb_revision", "kb_chunk", "task_manual_todo",
                "auth_session", "auth_grant", "auth_approval", "sys_audit_event", "sys_secret_vault"}) {
            try {
                jdbc.update("DELETE FROM " + table + " WHERE owner_id = ?", OWNER);
            } catch (RuntimeException ignored) {
                // 某些表可能无 owner_id（如 ai_model_usage 用 owner_id 是的；忽略异常兜底）
            }
        }
        jdbc.update("DELETE FROM sys_user WHERE user_id = ?", OWNER);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO sys_user (user_id, username, password_hash, role, status, timezone, quota_bytes)"
                        + " VALUES (?, ?, ?, 'USER', 'ACTIVE', 'Asia/Shanghai', 1073741824)",
                OWNER, USERNAME, "$2a$10$not-used-in-this-test");
        jdbc.update("INSERT INTO auth_session (session_id, owner_id, device_label, token_hash, status,"
                        + " expires_at, last_seen_at) VALUES (?, ?, 'p0v2-it', ?, 'ACTIVE', ?, ?)",
                SESSION_ID, OWNER, IdGenerator.sha256Hex(TOKEN), now.plusHours(2), now);
        fakeServer.clearCaptured();
    }

    // ==================================================================
    // AC-PROV-002：三种上游错误可分辨 + 未知能力保持 UNKNOWN
    // ==================================================================
    @Test
    @DisplayName("AC-PROV-002 上游 401/429/超时 分别映射 AUTH_FAILED / RATE_LIMITED / TIMEOUT，能力保持 UNKNOWN")
    void prov002DistinctErrors() throws Exception {
        String providerId = createProvider(fakeServer.baseUrl());

        fakeServer.setModelsMode(FakeOpenAiServer.ModelsMode.AUTH_401);
        JsonNode auth = probe(providerId);
        System.out.println("OBSERVE PROVIDER-002 AUTH_401 => " + auth);
        assertEquals("AUTH_FAILED", auth.path("status").asText());
        assertEquals("UNKNOWN", auth.path("capabilities").path("streaming").asText());

        fakeServer.setModelsMode(FakeOpenAiServer.ModelsMode.RATE_429);
        JsonNode rate = probe(providerId);
        System.out.println("OBSERVE PROVIDER-002 RATE_429 => " + rate);
        assertEquals("RATE_LIMITED", rate.path("status").asText());
        assertEquals("UNKNOWN", rate.path("capabilities").path("streaming").asText());

        fakeServer.setModelsMode(FakeOpenAiServer.ModelsMode.TIMEOUT, 3000L);
        JsonNode timeout = probe(providerId);
        System.out.println("OBSERVE PROVIDER-002 TIMEOUT => " + timeout);
        assertEquals("TIMEOUT", timeout.path("status").asText());
        assertEquals("UNKNOWN", timeout.path("capabilities").path("streaming").asText());

        // 对照：正常 200 才会被标 VERIFIED
        fakeServer.setModelsMode(FakeOpenAiServer.ModelsMode.OK);
        JsonNode ok = probe(providerId);
        System.out.println("OBSERVE PROVIDER-002 OK => " + ok);
        assertEquals("AVAILABLE", ok.path("status").asText());
        assertEquals("VERIFIED", ok.path("capabilities").path("streaming").asText());
    }

    // ==================================================================
    // AC-PROV-004 + AC-CHAT-002：真实网络中断（RST）→ 保留半段、非 COMPLETED
    // ==================================================================
    @Test
    @DisplayName("AC-PROV-004/AC-CHAT-002 上游中途 RST 断网：消息非 COMPLETED，已生成半段文本保留")
    void prov004Chat002NetworkDrop() throws Exception {
        String providerId = createProvider(rawDropServer.baseUrl());
        String sessionId = createSession("QA", providerId, "fake-model");

        String messageId = sendMessage(sessionId, "QA", providerId, "fake-model", "随便聊聊");
        JsonNode msg = awaitTerminal(messageId, 10_000L);
        System.out.println("OBSERVE PROV-004/CHAT-002 drop msg => " + msg);

        String status = msg.path("status").asText();
        String content = msg.path("contentText").asText();
        assertNotEquals("COMPLETED", status, "真实断网必须不能标 COMPLETED");
        assertTrue(List.of("INTERRUPTED", "FAILED").contains(status), "断网后状态应为 INTERRUPTED/FAILED，实际=" + status);
        assertTrue(content.contains("断网前的第一段"), "已收到的半段文本必须保留，实际内容=" + content);
        System.out.println("OBSERVE PROV-004/CHAT-002 status=" + status + " contentLen=" + content.length());
    }

    // ==================================================================
    // AC-PROV-004 后半：主动取消后迟到片段不追加为成功
    // ==================================================================
    @Test
    @DisplayName("AC-PROV-004 取消后迟到片段不追加：状态 CANCELLED，正文不含迟到片段")
    void prov004LateChunkAfterCancel() throws Exception {
        String providerId = createProvider(fakeServer.baseUrl());
        fakeServer.setChatMode(FakeOpenAiServer.ChatMode.LATE_AFTER_CANCEL);
        fakeServer.setLateDelayMs(1500L);
        String sessionId = createSession("QA", providerId, "fake-model");

        String messageId = sendMessage(sessionId, "QA", providerId, "fake-model", "讲个长故事");
        Thread.sleep(500L); // 让首帧先到
        mockMvc.perform(post("/api/v1/chat/messages/{id}/cancel", messageId).header("Authorization", AUTH))
                .andExpect(status().isOk());
        Thread.sleep(2500L); // 等迟到片段到达并被丢弃

        JsonNode msg = getMessage(messageId);
        System.out.println("OBSERVE PROV-004 late-after-cancel => " + msg);
        assertEquals("CANCELLED", msg.path("status").asText(), "主动取消后应为 CANCELLED");
        String content = msg.path("contentText").asText();
        assertFalse(content.contains("迟到片段"), "迟到片段绝不能被追加成答复，实际=" + content);
    }

    // ==================================================================
    // AC-MEM-005：撤回外发授权后，新请求 payload 不含该记忆；本地仍可读
    // ==================================================================
    @Test
    @DisplayName("AC-MEM-005 撤回外发：首次请求含记忆内容，撤回后 payload 不含；GET /memories/{id} 仍可读")
    void mem005RevokedMemoryNotSent() throws Exception {
        String providerId = createProvider(fakeServer.baseUrl());
        fakeServer.setChatMode(FakeOpenAiServer.ChatMode.COMPLETE);
        String sessionId = createSession("QA", providerId, "fake-model");

        String memoryContent = "我的车牌号是浙A12345（仅在本地可见）";
        MvcResult created = mockMvc.perform(post("/api/v1/memories")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "FACT",
                                "topicKey", "car_plate",
                                "scope", "GLOBAL",
                                "contentText", memoryContent,
                                "confirmed", true,
                                "allowExternalSend", true,
                                "statementType", "USER_EXPLICIT"))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode mem = readJson(created);
        String memoryId = mem.path("memoryId").asText();
        long version = mem.path("version").asLong();
        assertEquals("CONFIRMED", mem.path("status").asText());
        assertTrue(mem.path("allowExternalSend").asBoolean());

        // 第一次：允许外发 → 假服务应捕获到包含该记忆内容的真实请求体
        fakeServer.clearCaptured();
        sendMessage(sessionId, "QA", providerId, "fake-model", "我的车牌是多少？");
        awaitTerminalAsync();
        String before = fakeServer.lastChatRequestBodiesJoined();
        System.out.println("OBSERVE MEM-005 first payload contains memory? "
                + before.contains("浙A12345") + " (len=" + before.length() + ")");
        assertTrue(before.contains("浙A12345"), "外发授权时 payload 应含该记忆内容");

        // 撤回外发授权（AC-MEM-005 的「撤回外发」语义）：走 DELETE /memories/{id}，服务端置 REVOKED 且 allow_external_send=0
        mockMvc.perform(delete("/api/v1/memories/{id}", memoryId)
                        .param("expectedVersion", String.valueOf(version))
                        .header("Authorization", AUTH))
                .andExpect(status().isNoContent());

        // 第二次：撤回后 → 新请求 payload 不得再含该记忆内容
        fakeServer.clearCaptured();
        sendMessage(sessionId, "QA", providerId, "fake-model", "我的车牌是多少？");
        awaitTerminalAsync();
        String after = fakeServer.lastChatRequestBodiesJoined();
        System.out.println("OBSERVE MEM-005 second payload contains memory? "
                + after.contains("浙A12345") + " (len=" + after.length() + ")");
        assertFalse(after.contains("浙A12345"), "撤回外发后 payload 绝不能再带该记忆，实际 payload=" + after);

        // 本地仍可按许可读取（工程无 GET /memories/{id}，用列表接口按 id 定位，验证本地正文仍在）
        MvcResult listMem = mockMvc.perform(get("/api/v1/memories").header("Authorization", AUTH))
                .andExpect(status().isOk()).andReturn();
        JsonNode items = readJson(listMem).path("items");
        JsonNode target = null;
        for (JsonNode item : items) {
            if (memoryId.equals(item.path("memoryId").asText())) {
                target = item;
                break;
            }
        }
        assertNotNull(target, "本地列表接口应仍能读到该记忆（只是不再外发）");
        System.out.println("OBSERVE MEM-005 local read => status=" + target.path("status")
                + " allowExternalSend=" + target.path("allowExternalSend"));
        assertEquals(memoryContent, target.path("contentText").asText(), "同一记忆仍可经本地 API 读取");
        assertFalse(target.path("allowExternalSend").asBoolean());
    }

    // ==================================================================
    // AC-AGENT-004：步数上限 2 + 三步计划
    // ==================================================================
    @Test
    @DisplayName("AC-AGENT-004 planSteps 注入 3 步 + 预算 2：最多 2 步被派发，剩余不可派发且终止原因可见")
    void agent004StepBudget() throws Exception {
        List<String> grants = seedGrants();
        String taskRunId = createAgentTask("整理成笔记",
                List.of(Map.of("toolKey", "kb.search", "args", Map.of("query", "第1步")),
                        Map.of("toolKey", "kb.search", "args", Map.of("query", "第2步")),
                        Map.of("toolKey", "kb.search", "args", Map.of("query", "第3步"))),
                List.of(), grants, 2, 20, 300);

        agentRuntimeService.execute(taskRunId);

        JsonNode run = getTaskRun(taskRunId);
        int dispatched = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tool_invocation_attempt a JOIN agent_step s ON a.step_id = s.step_id"
                        + " WHERE s.agent_run_id = (SELECT agent_run_id FROM agent_run WHERE task_run_id = ?)",
                Integer.class, taskRunId);
        int stepRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_step WHERE agent_run_id = (SELECT agent_run_id FROM agent_run WHERE task_run_id = ?)",
                Integer.class, taskRunId);
        int skipped = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_step WHERE status='SKIPPED' AND agent_run_id = (SELECT agent_run_id FROM agent_run WHERE task_run_id = ?)",
                Integer.class, taskRunId);
        // 超预算被跳过的步骤必须带可读原因（reasonCode 落库在 artifact_ref_json.errorCode）
        int skippedWithReason = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_step WHERE status='SKIPPED'"
                        + " AND JSON_UNQUOTE(JSON_EXTRACT(artifact_ref_json,'$.errorCode'))='BUDGET_STEPS_EXCEEDED'"
                        + " AND agent_run_id = (SELECT agent_run_id FROM agent_run WHERE task_run_id = ?)",
                Integer.class, taskRunId);
        boolean budgetEvent = jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_event_log WHERE task_run_id = ? AND event_type='task.budget_exceeded'",
                Integer.class, taskRunId) > 0;
        System.out.println("OBSERVE AGENT-004 => run=" + run + " dispatched=" + dispatched
                + " stepRows=" + stepRows + " skipped=" + skipped
                + " skippedWithReason=" + skippedWithReason + " budgetEvent=" + budgetEvent);

        // 验收核心 1：最多 2 步被派发（<=maxSteps）
        assertTrue(dispatched <= 2, "最多只能派发 2 步，实际派发=" + dispatched);
        // 验收核心 2：第 3 步不得被静默丢弃——完整计划应落库为 3 个 agent_step 行
        assertEquals(3, stepRows, "完整计划应落库 3 步（不再规划期静默截断），实际步骤行=" + stepRows);
        // 验收核心 3：剩余步骤必须标记 SKIPPED，且终止原因可见（reasonCode 落库）
        assertTrue(skipped >= 1, "超预算的剩余步骤必须标记 SKIPPED，实际 skipped=" + skipped);
        assertTrue(skippedWithReason >= 1,
                "SKIPPED 步骤必须带 reasonCode=BUDGET_STEPS_EXCEEDED，实际=" + skippedWithReason);
        // 验收核心 4：必须有 task.budget_exceeded 事件（终止原因可见）
        assertTrue(budgetEvent, "必须写 task.budget_exceeded 事件");
        // 验收核心 5：任务终态必须是「预算超限」，绝不允许报成功
        String terminal = run.path("status").asText();
        assertNotEquals("SUCCEEDED", terminal, "预算超限任务绝不能报 SUCCEEDED");
        assertEquals("BUDGET_STEPS_EXCEEDED", run.path("errorCode").asText(),
                "任务 errorCode 必须是预算超限原因码");
    }

    // ==================================================================
    // AC-AGENT-005：「声称生成笔记但实际读回不一致」→ 任务不得成功、step FAILED、VERIFICATION_FAILED 审计
    // ==================================================================
    @Test
    @DisplayName("AC-AGENT-005 写入后重读核验不一致：step FAILED + VERIFICATION_FAILED 事件 + 任务非 SUCCEEDED + 审计")
    void agent005VerificationFailure() throws Exception {
        List<String> grants = seedGrants();
        String kbId = ensureKbBase();
        // 关键构造：kb.create_note 的 title 前后带空格。BuiltinToolExecutor.createNote 用**原始 title**（带空格）
        // 去比对 KbService 落库后（requireTitle 做了 trim）的标题 → 二者不等 → ToolVerificationException。
        // 这真实复刻了「工具声称写入了某标题的笔记，但重读回来实际不一致 → 不得标成功」的生产核验路径。
        String taskRunId = createAgentTask("写一篇标题带空格的笔记",
                List.of(Map.of("toolKey", "kb.create_note", "args", Map.of(
                        "kbId", kbId,
                        "title", "  P0V2 核验笔记  ",
                        "contentMarkdown", "# 核验"))),
                List.of(kbId), grants, 10, 20, 300);

        // 第 1 次 execute：kb.create_note 为 MEDIUM 风险 → 建审批单并挂起 WAITING_APPROVAL
        agentRuntimeService.execute(taskRunId);
        String approvalId = jdbc.queryForObject(
                "SELECT approval_id FROM auth_approval WHERE task_run_id = ? ORDER BY created_at DESC LIMIT 1",
                String.class, taskRunId);
        assertNotNull(approvalId, "高风险写必须先生成审批单");
        // 用户批准
        mockMvc.perform(post("/api/v1/auth/approvals/{id}/decision", approvalId)
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\",\"comment\":\"ok\"}"))
                .andExpect(status().isOk());

        // 第 2 次 execute：审批通过 → 执行 kb.create_note → 重读核验失败 → step FAILED / VERIFICATION_FAILED
        agentRuntimeService.execute(taskRunId);

        JsonNode run = getTaskRun(taskRunId);
        String stepStatus = jdbc.queryForObject(
                "SELECT status FROM agent_step WHERE agent_run_id = (SELECT agent_run_id FROM agent_run WHERE task_run_id = ?) ORDER BY step_no LIMIT 1",
                String.class, taskRunId);
        String stepError = jdbc.queryForObject(
                "SELECT JSON_UNQUOTE(JSON_EXTRACT(artifact_ref_json,'$.errorCode')) FROM agent_step WHERE agent_run_id = (SELECT agent_run_id FROM agent_run WHERE task_run_id = ?) ORDER BY step_no LIMIT 1",
                String.class, taskRunId);
        int verificationEvents = jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_event_log WHERE task_run_id = ? AND event_type='step.verification_failed'",
                Integer.class, taskRunId);
        int denyAudit = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_audit_event WHERE task_run_id = ? AND reason_code='VERIFICATION_FAILED'",
                Integer.class, taskRunId);
        int docCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kb_document WHERE owner_id = ?", Integer.class, OWNER);
        System.out.println("OBSERVE AGENT-005 => run=" + run + " stepStatus=" + stepStatus
                + " stepError=" + stepError + " verificationEvents=" + verificationEvents
                + " denyAudit=" + denyAudit + " docCount=" + docCount);

        assertEquals("FAILED", stepStatus, "重读核验不一致的步骤必须 FAILED");
        assertEquals("VERIFICATION_FAILED", stepError, "步骤失败原因必须是 VERIFICATION_FAILED");
        assertTrue(verificationEvents > 0, "必须产生 step.verification_failed 事件");
        assertTrue(denyAudit > 0, "必须留 VERIFICATION_FAILED 审计记录");
        assertNotEquals("SUCCEEDED", run.path("status").asText(), "核验失败的任务绝不能 SUCCEEDED");
    }

    // ==================================================================
    // AC-AGENT-006：写入后暂停→继续→取消：业务记录恰好 1 条；取消后无新步骤
    // ==================================================================
    @Test
    @DisplayName("AC-AGENT-006 写入后暂停/恢复/取消：业务记录恰好 1 条，取消后步骤不再派发")
    void agent006PauseResumeCancel() throws Exception {
        List<String> grants = seedGrants();
        String kbId = ensureKbBase();
        // 第 1 步：task.create_todo（LOW 写，无审批，产生 1 条业务记录）
        // 第 2 步：kb.create_note（MEDIUM 写，需审批 → 执行完第 1 步后停在第 2 步 WAITING_APPROVAL，非终态）
        String taskRunId = createAgentTask("写一条待办再写一篇笔记",
                List.of(Map.of("toolKey", "task.create_todo", "args", Map.of("title", "P0V2 唯一待办")),
                        Map.of("toolKey", "kb.create_note", "args", Map.of("kbId", kbId,
                                "title", "P0V2 笔记", "contentMarkdown", "# 笔记"))),
                List.of(kbId), grants, 10, 20, 300);

        agentRuntimeService.execute(taskRunId);
        int todoAfterStep1 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_manual_todo WHERE owner_id = ?", Integer.class, OWNER);
        JsonNode mid = getTaskRun(taskRunId);
        System.out.println("OBSERVE AGENT-006 after step1 => todoCount=" + todoAfterStep1 + " run=" + mid);

        // 写入完成后暂停（此时任务在 WAITING_APPROVAL，非终态，可暂停）
        mockMvc.perform(post("/api/v1/tasks/runs/{id}/pause", taskRunId).header("Authorization", AUTH))
                .andExpect(status().isOk());
        // 继续
        mockMvc.perform(post("/api/v1/tasks/runs/{id}/resume", taskRunId).header("Authorization", AUTH))
                .andExpect(status().isOk());
        // 取消
        mockMvc.perform(post("/api/v1/tasks/runs/{id}/cancel", taskRunId).header("Authorization", AUTH))
                .andExpect(status().isOk());

        // 取消后不应再派发任何步骤（不能再 execute）
        Thread.sleep(300L);
        JsonNode fin = getTaskRun(taskRunId);
        int todoFinal = jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_manual_todo WHERE owner_id = ?", Integer.class, OWNER);
        int docCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kb_document WHERE owner_id = ?", Integer.class, OWNER);
        int attemptCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tool_invocation_attempt a JOIN agent_step s ON a.step_id=s.step_id"
                        + " WHERE s.agent_run_id=(SELECT agent_run_id FROM agent_run WHERE task_run_id=?)",
                Integer.class, taskRunId);
        String step2Status = jdbc.queryForObject(
                "SELECT status FROM agent_step WHERE agent_run_id=(SELECT agent_run_id FROM agent_run WHERE task_run_id=?) ORDER BY step_no DESC LIMIT 1",
                String.class, taskRunId);
        System.out.println("OBSERVE AGENT-006 final => run=" + fin + " todoFinal=" + todoFinal
                + " docCount=" + docCount + " attempts=" + attemptCount + " step2Status=" + step2Status);

        assertEquals(1, todoFinal, "写入后暂停/恢复/取消，业务记录必须恰好 1 条");
        assertEquals(0, docCount, "第 2 步（需审批的笔记）在取消前从未批准，不得产生文档");
        assertEquals("CANCELLED", step2Status, "取消后未执行的步骤应为 CANCELLED，不得被派发成功");
    }

    // ==================================================================
    // helpers
    // ==================================================================

    private List<String> seedGrants() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<String> ids = new java.util.ArrayList<>();
        for (String domain : List.of("KB", "FILE", "TASK")) {
            for (String action : List.of("READ", "WRITE")) {
                String id = IdGenerator.nextId("grt_");
                jdbc.update("INSERT INTO auth_grant (grant_id, owner_id, grantee_type, resource_domain,"
                                + " resource_scope_ref, action_scope, grant_version, status, created_at, updated_at)"
                                + " VALUES (?, ?, 'AGENT', ?, '*', ?, 1, 'ACTIVE', ?, ?)",
                        id, OWNER, domain, action, ts(now), ts(now));
                ids.add(id);
            }
        }
        return ids;
    }

    private String createProvider(String baseUrl) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/providers")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "FakeProvider",
                                "baseUrl", baseUrl,
                                "apiKey", "sk-fake-key-0001",
                                "defaultModel", "fake-model",
                                "isMock", false))))
                .andExpect(status().isCreated())
                .andReturn();
        return readJson(res).path("providerId").asText();
    }

    private JsonNode probe(String providerId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/providers/{id}/probe", providerId)
                        .header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn();
        return readJson(res);
    }

    private String createSession(String mode, String providerId, String model) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/chat/sessions")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "P0V2 会话",
                                "mode", mode,
                                "providerId", providerId,
                                "model", model))))
                .andExpect(status().isCreated())
                .andReturn();
        return readJson(res).path("sessionId").asText();
    }

    private String sendMessage(String sessionId, String mode, String providerId, String model,
                               String content) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/chat/sessions/{id}/messages", sessionId)
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", content,
                                "mode", mode,
                                "providerId", providerId,
                                "model", model))))
                .andExpect(status().isAccepted())
                .andReturn();
        return readJson(res).path("messageId").asText();
    }

    private String createAgentTask(String goal, List<Map<String, Object>> planSteps,
                                   List<String> kbIds, List<String> grantIds,
                                   int maxSteps, int maxModelCalls, int timeoutSec)
            throws Exception {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("goal", goal);
        body.put("sourceType", "MANUAL");
        body.put("grantIds", grantIds);
        body.put("kbIds", kbIds);
        body.put("maxSteps", maxSteps);
        body.put("maxModelCalls", maxModelCalls);
        body.put("timeoutSec", timeoutSec);
        body.put("planSteps", planSteps);
        MvcResult res = mockMvc.perform(post("/api/v1/tasks/runs")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return readJson(res).path("taskRunId").asText();
    }

    /** 建一个本 owner 的知识库，返回 kbId（AC-AGENT-006 需要真实 kb 目标以便第 2 步进审批）。 */
    private String ensureKbBase() {
        String kbId = "kbb_p0v2_it";
        jdbc.update("INSERT INTO kb_base (kb_id, owner_id, name, description, status, created_at, updated_at)"
                        + " VALUES (?, ?, 'P0V2 知识库', 'p0v2', 'ACTIVE', ?, ?)"
                        + " ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at)",
                kbId, OWNER, ts(LocalDateTime.now(ZoneOffset.UTC)), ts(LocalDateTime.now(ZoneOffset.UTC)));
        return kbId;
    }

    private JsonNode getTaskRun(String taskRunId) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/tasks/runs/{id}", taskRunId).header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn();
        return readJson(res);
    }

    private JsonNode getMessage(String messageId) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/chat/messages/{id}", messageId).header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn();
        return readJson(res);
    }

    private JsonNode awaitTerminal(String messageId, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            last = getMessage(messageId);
            String status = last.path("status").asText();
            if (List.of("COMPLETED", "CANCELLED", "INTERRUPTED", "FAILED").contains(status)) {
                return last;
            }
            Thread.sleep(120L);
        }
        return last;
    }

    private void awaitTerminalAsync() throws InterruptedException {
        // 等异步生成线程把请求真正发出去并写完（假服务本地极快）
        Thread.sleep(700L);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static java.sql.Timestamp ts(LocalDateTime value) {
        return value == null ? null : java.sql.Timestamp.valueOf(value);
    }

    @SuppressWarnings("unused")
    private static void unused() {
        assertNotNull(null, "unused");
    }
}
