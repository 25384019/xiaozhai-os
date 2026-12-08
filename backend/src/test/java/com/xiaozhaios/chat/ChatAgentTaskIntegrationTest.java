package com.xiaozhaios.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.util.IdGenerator;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P0 尾巴两条验收的**真实链路**集成测试（独立 schema，不碰共享库）。
 *
 * <p>覆盖：</p>
 * <ol>
 *   <li>AC-CHAT-004：HTTP 发起 AGENT 模式消息 → 响应带 {@code taskRunId}
 *       → {@code GET /api/v1/tasks/runs/{id}} 200 且对得上
 *       → DB 里 {@code task_run.source_type='CHAT_AGENT'}、{@code agent_run} 真实存在
 *       → 助手消息 {@code linked_task_run_id} 已回填；</li>
 *   <li>AC-CHAT-004 后半句：QA 模式同一路径不新增任何 {@code task_run} 行；</li>
 *   <li>AC-TOOL-002：45 分钟计时（用 1 秒代替，协议与状态机一致）到期后
 *       只写入一条 {@code ws_notification}，重复读取仍然是 1 条，
 *       且能在 {@code GET /api/v1/tasks/notifications} 查到。</li>
 * </ol>
 *
 * <p>隔离方式：独立 schema {@code xiaozhaios_chatfix}（同实例 127.0.0.1:3307），
 * 由 {@code sql/schema.sql} 改库名后导入；调度器扫描间隔调到 1 小时，
 * 避免任务真的被执行、让断言可重复。默认 {@code mvn test} 会整体跳过。</p>
 *
 * <p>运行：{@code mvn -o -Dtest=ChatAgentTaskIntegrationTest -Dxiaozhai.it.chatfix=true test}</p>
 */
@EnabledIfSystemProperty(named = "xiaozhai.it.chatfix", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_chatfix"
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"
                + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                + "&useSSL=false&allowPublicKeyRetrieval=true",
        "xiaozhai.task.scan-interval-ms=3600000",
        "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.storage.root-dir=./target/it-chatfix-storage",
        "xiaozhai.vector.background-index-enabled=false"
})
@AutoConfigureMockMvc
class ChatAgentTaskIntegrationTest {

    private static final String OWNER = "usr_chatfix_it";
    private static final String USERNAME = "chatfix_it";
    private static final String TOKEN = "xz_chatfix_integration_token_0001";
    private static final String SESSION_ID = "ses_chatfix_it";
    private static final String AUTH = "Bearer " + TOKEN;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetIsolatedData() {
        // 该 schema 只服务本测试，可整体清理以保证断言确定性（子表在前，父表在后）
        for (String table : new String[]{
                "chat_stream_event", "chat_message", "chat_session", "mem_usage_log",
                "task_event_log", "agent_step", "tool_invocation_attempt", "agent_plan",
                "agent_run", "task_run", "ws_notification", "ai_provider_config",
                "prod_timer_session", "auth_session", "auth_grant", "sys_audit_event"}) {
            jdbc.update("DELETE FROM " + table + " WHERE owner_id = ?", OWNER);
        }
        jdbc.update("DELETE FROM sys_user WHERE user_id = ?", OWNER);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO sys_user (user_id, username, password_hash, role, status, timezone, quota_bytes)"
                        + " VALUES (?, ?, ?, 'USER', 'ACTIVE', 'Asia/Shanghai', 1073741824)",
                OWNER, USERNAME, "$2a$10$not-used-in-this-test");
        jdbc.update("INSERT INTO auth_session (session_id, owner_id, device_label, token_hash, status,"
                        + " expires_at, last_seen_at) VALUES (?, ?, 'chatfix-it', ?, 'ACTIVE', ?, ?)",
                SESSION_ID, OWNER, IdGenerator.sha256Hex(TOKEN), now.plusHours(2), now);
    }

    // ==================================================================
    // AC-CHAT-004
    // ==================================================================

    @Test
    @DisplayName("AGENT 模式：HTTP 发起后生成可查询的 task_run，taskRunId 回填响应与助手消息")
    void agentModeCreatesQueryableTaskRun() throws Exception {
        String sessionId = createSession("AGENT");

        MvcResult send = mockMvc.perform(post("/api/v1/chat/sessions/{id}/messages", sessionId)
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"把《周报》标题改成 2026 年第 49 周\",\"mode\":\"AGENT\"}"))
                .andExpect(status().isAccepted())
                .andReturn();
        JsonNode body = readJson(send);
        String taskRunId = body.path("taskRunId").asText(null);
        String messageId = body.path("messageId").asText(null);
        assertNotNull(taskRunId, "AGENT 模式响应必须带 taskRunId");
        assertTrue(taskRunId.startsWith("tsk_"), "taskRunId 必须来自真实 task_run：" + taskRunId);
        assertNotNull(messageId);

        // 1) 真实任务行：来源类型、归属、状态都必须是生产路径写出来的
        Integer runCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_run WHERE task_run_id = ? AND owner_id = ?"
                        + " AND source_type = 'CHAT_AGENT' AND status = 'QUEUED'",
                Integer.class, taskRunId, OWNER);
        assertEquals(1, runCount, "必须写入真实 task_run（source_type=CHAT_AGENT）");
        Integer agentCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_run WHERE task_run_id = ? AND owner_id = ? AND goal_text = ?",
                Integer.class, taskRunId, OWNER, "把《周报》标题改成 2026 年第 49 周");
        assertEquals(1, agentCount, "必须同时建立 agent_run（走 TaskRunService 生产路径）");

        // 2) 助手消息回填
        String linked = jdbc.queryForObject(
                "SELECT linked_task_run_id FROM chat_message WHERE message_id = ?", String.class, messageId);
        assertEquals(taskRunId, linked, "助手消息必须回填 linked_task_run_id");
        mockMvc.perform(get("/api/v1/chat/messages/{id}", messageId).header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskRunId").value(taskRunId));

        // 3) 验收要求的可查询路径：GET /api/v1/tasks/runs/{id}
        mockMvc.perform(get("/api/v1/tasks/runs/{id}", taskRunId).header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskRunId").value(taskRunId))
                .andExpect(jsonPath("$.status").value("QUEUED"));
    }

    @Test
    @DisplayName("QA 模式：同一句修改指令不新增 task_run（普通问答不写数据）")
    void qaModeWritesNoTaskRun() throws Exception {
        int before = countTaskRuns();
        String sessionId = createSession("QA");

        MvcResult send = mockMvc.perform(post("/api/v1/chat/sessions/{id}/messages", sessionId)
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"把《周报》标题改成 2026 年第 49 周\",\"mode\":\"QA\"}"))
                .andExpect(status().isAccepted())
                .andReturn();
        JsonNode body = readJson(send);
        assertEquals("", body.path("taskRunId").asText(""), "QA 模式 taskRunId 必须为空");
        assertEquals(before, countTaskRuns(), "QA 模式不得新增 task_run");
    }

    // ==================================================================
    // AC-TOOL-002
    // ==================================================================

    @Test
    @DisplayName("计时到期只写一条服务端通知，重复读取仍是 1 条，并出现在通知列表")
    void timerExpiryProducesExactlyOneNotification() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/tools/timers")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"COUNTDOWN\",\"durationSec\":1}"))
                .andExpect(status().isCreated())
                .andReturn();
        String timerId = readJson(created).path("timerId").asText(null);
        assertNotNull(timerId);

        // 等待到期（服务端以 endAtUtc 为准，读接口会惰性推进状态）
        Thread.sleep(1200L);

        mockMvc.perform(get("/api/v1/tools/timers/{id}", timerId).header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        // 再读两次（模拟「切换应用再回来」反复轮询）：不得产生第二条
        mockMvc.perform(get("/api/v1/tools/timers/{id}", timerId).header("Authorization", AUTH))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mockMvc.perform(get("/api/v1/tools/timers/{id}", timerId).header("Authorization", AUTH))
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        String dedupeKey = "timer:" + timerId + ":COMPLETED";
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ws_notification WHERE owner_id = ? AND dedupe_key = ?",
                Integer.class, OWNER, dedupeKey);
        assertEquals(1, rows, "同一计时器只能有一条结束通知（唯一键去重）");

        MvcResult list = mockMvc.perform(get("/api/v1/tasks/notifications").header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = readJson(list).path("items");
        int matched = 0;
        for (JsonNode item : items) {
            if ("TIMER".equals(item.path("sourceType").asText())
                    && timerId.equals(item.path("sourceId").asText())) {
                matched++;
                assertEquals("计时结束", item.path("title").asText());
            }
        }
        assertEquals(1, matched, "通知中心必须能查到且只能查到 1 条计时结束通知");
    }

    @Test
    @DisplayName("到期后紧跟非法动作（PAUSE→409）：提醒已独立事务提交，不会被回滚，也不会二次提醒")
    void expiryNotificationSurvivesFollowingActionConflict() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/tools/timers")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"COUNTDOWN\",\"durationSec\":1}"))
                .andExpect(status().isCreated())
                .andReturn();
        String timerId = readJson(created).path("timerId").asText(null);
        assertNotNull(timerId);
        Thread.sleep(1200L);

        // 到期 + 同一请求里要 PAUSE：状态已被推进为 COMPLETED，动作必然 409
        mockMvc.perform(patch("/api/v1/tools/timers/{id}", timerId)
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"PAUSE\"}"))
                .andExpect(status().isConflict());

        String dedupeKey = "timer:" + timerId + ":COMPLETED";
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ws_notification WHERE owner_id = ? AND dedupe_key = ?",
                Integer.class, OWNER, dedupeKey);
        assertEquals(1, rows, "409 不得把已经提交的到期提醒回滚掉");

        // 再读一次也不产生第二条
        mockMvc.perform(get("/api/v1/tools/timers/{id}", timerId).header("Authorization", AUTH))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        Integer after = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ws_notification WHERE owner_id = ? AND dedupe_key = ?",
                Integer.class, OWNER, dedupeKey);
        assertEquals(1, after, "重复读取仍是 1 条");
    }

    // ==================================================================
    // helpers
    // ==================================================================

    private String createSession(String mode) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/chat/sessions")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"P0 尾巴验证\",\"mode\":\"" + mode + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String sessionId = readJson(created).path("sessionId").asText(null);
        assertNotNull(sessionId);
        return sessionId;
    }

    private int countTaskRuns() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_run WHERE owner_id = ?", Integer.class, OWNER);
        return count == null ? 0 : count;
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
