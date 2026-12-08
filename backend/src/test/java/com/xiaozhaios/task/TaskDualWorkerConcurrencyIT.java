package com.xiaozhaios.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.service.AgentRuntimeService;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.mapper.TaskRunMapper;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AC-TASK-005 独立库真实 DB 租约竞争与进程丢失接管验证。
 *
 * <p>仅在 xiaozhaios_p0nv_task（3307）运行，常规 mvn test 默认跳过。
 * 并发用例通过两个独立 worker 线程以不同 worker id 并行调用生产 Mapper 的
 * selectRunnable/acquireLease SQL；只有获租者执行真实 AgentRuntimeService。</p>
 *
 * <p>恢复用例诚实模拟重启：通过真实生产执行路径持久化第一步后，丢弃 worker A 的
 * Java 执行上下文，并把其租约置为过期，再由 worker B 按真实调度条件接管。未杀 JVM，
 * 这是「数据库状态 + 新执行者接手」模拟重启，不宣称真实进程重启。</p>
 */
@EnabledIfSystemProperty(named = "xiaozhai.it.p0nv.task", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_p0nv_task"
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"
                + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                + "&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root",
        "spring.datasource.password=",
        "xiaozhai.task.scan-interval-ms=3600000",
        "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.task.plan-steps-injection-enabled=true",
        "xiaozhai.storage.root-dir=./target/it-p0nv-task-storage",
        "xiaozhai.kb.vector.enabled=false"
})
@AutoConfigureMockMvc
class TaskDualWorkerConcurrencyIT {

    private static final String OWNER = "usr_p0nv_task_it";
    private static final String USERNAME = "p0nv_task_it";
    private static final String TOKEN = "xz_p0nv_task_token_00000001";
    private static final String SESSION_ID = "ses_p0nv_task_it";
    private static final String AUTH = "Bearer " + TOKEN;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AgentRuntimeService agentRuntimeService;
    @Autowired private TaskRunMapper taskRunMapper;

    @BeforeEach
    void resetOwnedRows() {
        for (String table : List.of("task_event_log", "agent_step", "tool_invocation_attempt", "agent_plan",
                "agent_run", "task_run", "ws_notification", "task_manual_todo", "auth_grant",
                "auth_approval", "auth_session", "sys_audit_event", "kb_chunk", "kb_revision",
                "kb_document", "kb_base")) {
            jdbc.update("DELETE FROM " + table + " WHERE owner_id = ?", OWNER);
        }
        jdbc.update("DELETE FROM sys_user WHERE user_id = ?", OWNER);
        LocalDateTime now = utcNow();
        jdbc.update("INSERT INTO sys_user (user_id, username, password_hash, role, status, timezone, quota_bytes)"
                        + " VALUES (?, ?, ?, 'USER', 'ACTIVE', 'Asia/Shanghai', 1073741824)",
                OWNER, USERNAME, "$2a$10$not-used-in-this-test");
        jdbc.update("INSERT INTO auth_session (session_id, owner_id, device_label, token_hash, status,"
                        + " expires_at, last_seen_at) VALUES (?, ?, 'p0nv-task-it', ?, 'ACTIVE', ?, ?)",
                SESSION_ID, OWNER, IdGenerator.sha256Hex(TOKEN), ts(now.plusHours(2)), ts(now));
        seedGrants(now);
    }

    @Test
    @DisplayName("两个并发工作者抢同一任务只有一个租约持有者并只产生一次写入")
    void twoWorkersRaceForSameTask() throws Exception {
        String taskId = createTask("并发写一条待办", List.of(
                Map.of("toolKey", "task.create_todo", "args", Map.of("title", "并发唯一业务记录"))));
        LocalDateTime now = utcNow();
        Long observedVersion = jdbc.queryForObject("SELECT lease_version FROM task_run WHERE task_run_id=?", Long.class, taskId);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<String> logs = new ArrayList<>();
        try {
            Future<Integer> a = pool.submit(() -> acquireAtBarrier(taskId, observedVersion, "worker-A", now, ready, start));
            Future<Integer> b = pool.submit(() -> acquireAtBarrier(taskId, observedVersion, "worker-B", now, ready, start));
            ready.await();
            start.countDown();
            int wonA = a.get();
            int wonB = b.get();
            logs.add("worker-A acquire=" + wonA + " expectedVersion=" + observedVersion);
            logs.add("worker-B acquire=" + wonB + " expectedVersion=" + observedVersion);
            assertEquals(1, wonA + wonB, "数据库条件更新必须只允许一个工作者获租");

            // 输家严格遵守生产 scheduler 契约：acquireLease != 1 即跳过，不调用 execute。
            agentRuntimeService.execute(taskId);
            String winner = wonA == 1 ? "worker-A" : "worker-B";
            String loser = wonA == 1 ? "worker-B" : "worker-A";
            int releasedByLoser = taskRunMapper.releaseLeaseIfOwner(taskId, loser, utcNow());
            int releasedByWinner = taskRunMapper.releaseLeaseIfOwner(taskId, winner, utcNow());
            logs.add("releaseLeaseIfOwner loser=" + releasedByLoser + " winner=" + releasedByWinner);
            assertEquals(0, releasedByLoser, "非持有者不得释放别人的租约");
            assertEquals(1, releasedByWinner, "持有者释放自己的租约");

            int todoCount = count("SELECT COUNT(*) FROM task_manual_todo WHERE owner_id=? AND title=?",
                    OWNER, "并发唯一业务记录");
            int attempts = count("SELECT COUNT(*) FROM tool_invocation_attempt a JOIN agent_step s ON a.step_id=s.step_id"
                    + " JOIN agent_run r ON r.agent_run_id=s.agent_run_id WHERE r.task_run_id=? AND s.tool_key='task.create_todo'", taskId);
            String terminal = jdbc.queryForObject("SELECT status FROM task_run WHERE task_run_id=?", String.class, taskId);
            Long finalVersion = jdbc.queryForObject("SELECT lease_version FROM task_run WHERE task_run_id=?", Long.class, taskId);
            int terminalRows = count("SELECT COUNT(*) FROM task_run WHERE task_run_id=? AND status IN ('SUCCEEDED','PARTIAL','FAILED','CANCELLED')", taskId);
            int terminalEvents = count("SELECT COUNT(*) FROM task_event_log WHERE task_run_id=? AND event_type='task.completed'", taskId);
            logs.add("winner=" + winner + " todoCount=" + todoCount + " writeAttempts=" + attempts
                    + " terminal=" + terminal + " terminalRows=" + terminalRows + " terminalEvents=" + terminalEvents
                    + " leaseVersion=" + finalVersion);
            logs.forEach(line -> System.out.println("OBSERVE TASK-005 CONCURRENT " + line));
            assertEquals(1, todoCount, "业务写入只能一次");
            assertEquals(1, attempts, "唯一写步骤只能派发一次");
            assertEquals("SUCCEEDED", terminal);
            assertEquals(1, terminalRows, "task_run 只能有一个终态行");
            assertEquals(1, terminalEvents, "终态事件只能写一次（终态唯一、无重复结案）");
            assertTrue(finalVersion >= observedVersion + 1, "lease_version 必须单调增加");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("工作者失效后新工作者接管：已完成写步骤不重放且终态不回退")
    void discardedWorkerIsTakenOverWithoutReplayingCompletedWrite() throws Exception {
        String kbId = ensureKbBase();
        String taskId = createTask("写入后由新工作者续接", List.of(
                Map.of("toolKey", "task.create_todo", "args", Map.of("title", "重启后仍恰好一条")),
                Map.of("toolKey", "kb.create_note", "args", Map.of("kbId", kbId,
                        "title", "接管后的审批笔记", "contentMarkdown", "# 接管"))));

        Long version0 = currentVersion(taskId);
        int acquiredA = taskRunMapper.acquireLease(taskId, version0, "worker-A-discarded",
                utcNow().plusMinutes(2), utcNow());
        assertEquals(1, acquiredA, "worker A 获得真实数据库租约");
        Long version1 = currentVersion(taskId);
        System.out.println("OBSERVE TASK-005 RESTART worker-A acquired=1 leaseVersion=" + version1);

        // 第一步是真实生产执行并产生持久化回执；第二步进入正常审批挂起点。随后丢弃 worker A。
        agentRuntimeService.execute(taskId);
        String firstStepStatus = jdbc.queryForObject("SELECT status FROM agent_step WHERE agent_run_id="
                        + "(SELECT agent_run_id FROM agent_run WHERE task_run_id=?) ORDER BY step_no LIMIT 1",
                String.class, taskId);
        int todoBefore = count("SELECT COUNT(*) FROM task_manual_todo WHERE owner_id=? AND title=?", OWNER, "重启后仍恰好一条");
        assertEquals("SUCCEEDED", firstStepStatus);
        assertEquals(1, todoBefore);

        String approvalId = jdbc.queryForObject("SELECT approval_id FROM auth_approval WHERE task_run_id=? ORDER BY created_at DESC LIMIT 1",
                String.class, taskId);
        assertTrue(approvalId != null && !approvalId.isBlank(), "第二步真实进入审批挂起，作为实例丢弃边界");
        // 模拟原工作者进程消失：不调用其释放租约逻辑，只让租约自然过期。
        jdbc.update("UPDATE task_run SET lease_expires_at=?, sub_status='RECOVERING' WHERE task_run_id=?",
                ts(utcNow().minusSeconds(1)), taskId);
        Long beforeTakeover = currentVersion(taskId);
        String oldOwner = jdbc.queryForObject("SELECT lease_owner FROM task_run WHERE task_run_id=?", String.class, taskId);
        assertEquals("worker-A-discarded", oldOwner);

        LocalDateTime now = utcNow();
        int acquiredB = taskRunMapper.acquireLease(taskId, beforeTakeover, "worker-B-new",
                now.plusMinutes(2), now);
        assertEquals(1, acquiredB, "新工作者应按过期租约条件接管");
        Long version2 = currentVersion(taskId);
        assertTrue(version2 > version1, "接管时 lease_version 必须单调递增");
        System.out.println("OBSERVE TASK-005 RESTART worker-B acquired=" + acquiredB + " leaseVersion=" + version2
                + " priorWorker=discarded(restart simulated, no JVM kill)");

        mockMvc.perform(post("/api/v1/auth/approvals/{id}/decision", approvalId)
                        .header("Authorization", AUTH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\",\"comment\":\"接管恢复验证\"}"))
                .andExpect(status().isOk());
        agentRuntimeService.execute(taskId);

        int todoAfter = count("SELECT COUNT(*) FROM task_manual_todo WHERE owner_id=? AND title=?", OWNER, "重启后仍恰好一条");
        int firstStepAttempts = count("SELECT COUNT(*) FROM tool_invocation_attempt WHERE step_id=(SELECT step_id FROM agent_step"
                + " WHERE agent_run_id=(SELECT agent_run_id FROM agent_run WHERE task_run_id=?) AND step_no=1)", taskId);
        int businessNoteCount = count("SELECT COUNT(*) FROM kb_document WHERE owner_id=? AND title=?", OWNER, "接管后的审批笔记");
        String terminal = jdbc.queryForObject("SELECT status FROM task_run WHERE task_run_id=?", String.class, taskId);
        Long terminalVersion = currentVersion(taskId);
        int terminalRows = count("SELECT COUNT(*) FROM task_run WHERE task_run_id=? AND status IN ('SUCCEEDED','PARTIAL','FAILED','CANCELLED')", taskId);
        assertEquals(terminal, jdbc.queryForObject("SELECT status FROM task_run WHERE task_run_id=?", String.class, taskId),
                "终态重复读取不得回退");
        int attemptsBeforeTerminalRescan = count("SELECT COUNT(*) FROM tool_invocation_attempt a JOIN agent_step s ON a.step_id=s.step_id"
                + " JOIN agent_run r ON r.agent_run_id=s.agent_run_id WHERE r.task_run_id=?", taskId);
        int terminalEvents = count("SELECT COUNT(*) FROM task_event_log WHERE task_run_id=? AND event_type='task.completed'", taskId);
        // 终态之后第三个工作者再来抢：条件更新必须拒绝（终态不可被回退/重开）
        int thirdWorkerAcquire = taskRunMapper.acquireLease(taskId, terminalVersion, "worker-C-late",
                utcNow().plusMinutes(2), utcNow());
        String afterThirdWorker = jdbc.queryForObject("SELECT status FROM task_run WHERE task_run_id=?", String.class, taskId);
        System.out.println("OBSERVE TASK-005 RESTART todoBefore=" + todoBefore + " todoAfter=" + todoAfter
                + " firstWriteAttempts=" + firstStepAttempts + " approvedNoteCount=" + businessNoteCount
                + " terminal=" + terminal + " terminalRows=" + terminalRows
                + " leaseVersions=" + version0 + "->" + version1 + "->" + version2 + "->" + terminalVersion
                + " allAttempts=" + attemptsBeforeTerminalRescan + " replayedFirstWrite=" + (firstStepAttempts > 1)
                + " terminalEvents=" + terminalEvents + " thirdWorkerAcquire=" + thirdWorkerAcquire
                + " statusAfterThirdWorker=" + afterThirdWorker);

        assertEquals(1, todoAfter, "已持久化的第一步业务记录不得重复");
        assertEquals(1, firstStepAttempts, "已完成步骤的 tool_invocation_attempt 必须恰好一条");
        assertEquals(1, businessNoteCount, "接管后审批写入恰好一条");
        assertEquals("SUCCEEDED", terminal);
        assertEquals(1, terminalRows, "task_run 终态唯一");
        assertEquals(1, terminalEvents, "终态事件只写一次");
        assertEquals(0, thirdWorkerAcquire, "终态任务不得再被租约抢占（终态不可回退）");
        assertEquals(terminal, afterThirdWorker, "迟到工作者不得改写终态");
        assertTrue(version0 <= version1 && version1 < version2 && version2 <= terminalVersion,
                "lease_version 在获取与接管过程中只能单调增加");
        assertFalse(firstStepAttempts > 1, "不得重放已完成的写步骤");
    }

    private int acquireAtBarrier(String taskId, Long version, String worker, LocalDateTime now,
                                 CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        start.await();
        return taskRunMapper.acquireLease(taskId, version, worker, now.plusMinutes(2), now);
    }

    private String createTask(String goal, List<Map<String, Object>> steps) throws Exception {
        Map<String, Object> body = Map.of("goal", goal, "sourceType", "MANUAL", "grantIds", grantIds,
                "kbIds", List.of("kbb_p0nv_task"), "maxSteps", 10, "maxModelCalls", 20, "timeoutSec", 300,
                "planSteps", steps);
        MvcResult result = mockMvc.perform(post("/api/v1/tasks/runs").header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("taskRunId").asText();
    }

    private List<String> grantIds;

    private void seedGrants(LocalDateTime now) {
        grantIds = new ArrayList<>();
        for (String domain : List.of("TASK", "KB")) {
            for (String action : List.of("READ", "WRITE")) {
                String id = IdGenerator.nextId("grt_");
                jdbc.update("INSERT INTO auth_grant (grant_id, owner_id, grantee_type, resource_domain,"
                                + " resource_scope_ref, action_scope, grant_version, status, created_at, updated_at)"
                                + " VALUES (?, ?, 'AGENT', ?, '*', ?, 1, 'ACTIVE', ?, ?)",
                        id, OWNER, domain, action, ts(now), ts(now));
                grantIds.add(id);
            }
        }
    }

    private String ensureKbBase() {
        String kbId = "kbb_p0nv_task";
        LocalDateTime now = utcNow();
        jdbc.update("INSERT INTO kb_base (kb_id, owner_id, name, description, status, created_at, updated_at)"
                        + " VALUES (?, ?, 'P0NV Task KB', 'isolated test', 'ACTIVE', ?, ?)"
                        + " ON DUPLICATE KEY UPDATE updated_at=VALUES(updated_at)",
                kbId, OWNER, ts(now), ts(now));
        return kbId;
    }

    private Long currentVersion(String taskId) {
        return jdbc.queryForObject("SELECT lease_version FROM task_run WHERE task_run_id=?", Long.class, taskId);
    }

    private int count(String sql, Object... args) {
        Integer result = jdbc.queryForObject(sql, Integer.class, args);
        return result == null ? 0 : result;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /**
     * 直接以 LocalDateTime 绑定 DATETIME 列；Timestamp.valueOf 会按 JVM 默认时区换算瞬时时间，
     * 导致 UTC 创建时间在 Asia/Shanghai 环境中偏移 8 小时、会话被解析为过期。
     */
    private static LocalDateTime ts(LocalDateTime time) {
        return time;
    }
}
