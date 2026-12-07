package com.xiaozhaios.task;

import com.xiaozhaios.core.entity.WsNotification;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 任务可靠性集成测试（AC-TASK-007 + 崩溃恢复 8 项）——**只在隔离库上跑**。
 *
 * <p>为什么单独隔离一层：崩溃注入需要在 SQL 层直接构造
 * {@code RUNNING + sub_status=NULL + 租约过期} 这类状态，绝不能碰共享库
 * {@code xiaozhaios}（那会干扰 8080 上正在跑的真实调度器与用户数据）。</p>
 *
 * <p>隔离方式：独立 schema {@code xiaozhaios_agt03}（同实例 127.0.0.1:3307），
 * 由 {@code docs/implementation-review/P0-final/scripts/it-db-setup.ps1} 从
 * {@code sql/schema.sql + sql/seed_demo.sql} 初始化。本测试启动一个真实 Spring 上下文
 * （含真实 MyBatis Mapper / 调度器 Bean），但把扫描间隔调到 1 小时，
 * 所有调度动作由用例显式调用 {@link TaskRunMapper} 的生产方法触发，结果可重复。</p>
 *
 * <p>运行：{@code mvn -o -Dtest=TaskReliabilityIntegrationTest -Dxiaozhai.it=true test}
 * （未显式开启时会整体跳过，默认 {@code mvn test} 不受影响）。</p>
 */
@EnabledIfSystemProperty(named = "xiaozhai.it", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_agt03"
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"
                + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                + "&useSSL=false&allowPublicKeyRetrieval=true",
        "xiaozhai.task.scan-interval-ms=3600000",
        "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.storage.root-dir=./target/it-storage"
})
class TaskReliabilityIntegrationTest {

    private static final String OWNER = "usr_it_agenttask";

    @Autowired
    private TaskRunMapper taskRunMapper;
    @Autowired
    private TaskNotificationService notificationService;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanIsolatedDb() {
        // 该 schema 只服务于本测试（隔离库），可以整体清空以保证断言确定性
        jdbc.update("DELETE FROM task_run");
        jdbc.update("DELETE FROM ws_notification");
        jdbc.update("DELETE FROM task_event_log");
    }

    // ==================================================================
    // 1. Worker 执行中异常退出 → 调度器接管（DEF-011 修复）
    // ==================================================================

    @Test
    @DisplayName("崩溃现场 RUNNING+sub_status=NULL+租约过期 能被调度器重新选中并接管")
    void crashedWorkerRowIsTakenOver() {
        LocalDateTime now = utcNow();
        // 完全复刻崩溃现场：抢到租约时 sub_status 被置 NULL，随后 JVM 被杀
        insertRun("tsk_crash_1", "RUNNING", null, 3L, now.minusMinutes(5), now.minusMinutes(10));

        List<TaskRun> runnable = taskRunMapper.selectRunnable(now, 8);
        assertTrue(containsRun(runnable, "tsk_crash_1"),
                "崩溃任务必须被 selectRunnable 扫到，否则任务会永久卡死");

        int acquired = taskRunMapper.acquireLease("tsk_crash_1", 3L, "node-it", now.plusSeconds(60), now);
        assertEquals(1, acquired, "租约过期后必须能接管，影响行数应为 1");

        TaskRun after = taskRunMapper.selectById("tsk_crash_1");
        assertEquals("RUNNING", after.getStatus());
        assertNull(after.getSubStatus(), "接管时应清空 sub_status，交由执行状态机重新判定");
        assertEquals("node-it", after.getLeaseOwner());
        assertEquals(4L, after.getLeaseVersion(), "lease_version 必须 +1，防止旧持有者继续写");
    }

    // ==================================================================
    // 2. 服务重启后任务识别（判据全部来自 DB，不依赖内存）
    // ==================================================================

    @Test
    @DisplayName("重启后 QUEUED / 可恢复任务仍能被新实例领取（DB 状态即真相）")
    void queuedAndRecoverableTasksArePickedUpAfterRestart() {
        LocalDateTime now = utcNow();
        insertRun("tsk_restart_queued", "QUEUED", null, 0L, null, now.minusMinutes(2));
        insertRun("tsk_restart_recovering", "RUNNING", "RECOVERING", 7L, now.minusMinutes(1), now.minusMinutes(3));

        List<TaskRun> runnable = taskRunMapper.selectRunnable(now, 8);
        assertTrue(containsRun(runnable, "tsk_restart_queued"), "QUEUED 任务重启后必须可被领取");
        assertTrue(containsRun(runnable, "tsk_restart_recovering"), "RECOVERING 且租约过期的任务必须可被接管");

        // 模拟"新实例启动后的第一次抢占"：没有任何内存态，只凭 DB 中当前 lease_version
        assertEquals(1, taskRunMapper.acquireLease("tsk_restart_queued", 0L, "node-new", now.plusSeconds(60), now));
        assertEquals(1, taskRunMapper.acquireLease("tsk_restart_recovering", 7L, "node-new", now.plusSeconds(60), now));
    }

    // ==================================================================
    // 3. 租约乐观锁：同一时刻只允许一个执行者
    // ==================================================================

    @Test
    @DisplayName("lease_version 乐观锁让并发执行者只有一个成功，租约未过期时不可抢")
    void leaseVersionAllowsExactlyOneExecutor() {
        LocalDateTime now = utcNow();
        insertRun("tsk_lease_1", "QUEUED", null, 0L, null, now.minusMinutes(1));

        assertEquals(1, taskRunMapper.acquireLease("tsk_lease_1", 0L, "node-A", now.plusSeconds(60), now),
                "第一个执行者拿到租约");
        assertEquals(0, taskRunMapper.acquireLease("tsk_lease_1", 0L, "node-B", now.plusSeconds(60), now),
                "陈旧 lease_version 必须被拒绝（被 A 抢走后版本已变为 1）");
        assertEquals(0, taskRunMapper.acquireLease("tsk_lease_1", 1L, "node-B", now.plusSeconds(60), now),
                "版本正确但租约未过期，也不能抢（B 不能打断 A）");

        // 让租约过期，允许接管；两个并发候选里仍然只有一个能成功
        jdbc.update("UPDATE task_run SET lease_expires_at = ? WHERE task_run_id = ?",
                ts(now.minusSeconds(1)), "tsk_lease_1");
        assertEquals(1, taskRunMapper.acquireLease("tsk_lease_1", 1L, "node-B", now.plusSeconds(60), now),
                "租约过期后 B 接管成功");
        assertEquals(0, taskRunMapper.acquireLease("tsk_lease_1", 1L, "node-C", now.plusSeconds(60), now),
                "同一版本的第二个人失败：乐观锁保证唯一执行者");

        TaskRun after = taskRunMapper.selectById("tsk_lease_1");
        assertEquals("node-B", after.getLeaseOwner());
        assertEquals(2L, after.getLeaseVersion());
    }

    // ==================================================================
    // 4. WAITING 状态隔离：不得被反复抢占
    // ==================================================================

    @Test
    @DisplayName("WAITING_CLARIFICATION / PAUSED 不被调度器抢占（防止队列饥饿）")
    void waitingClarificationAndPausedAreIsolated() {
        LocalDateTime now = utcNow();
        insertRun("tsk_wait_clarify", "RUNNING", "WAITING_CLARIFICATION", 9L, now.minusMinutes(30), now.minusMinutes(40));
        insertRun("tsk_wait_paused", "RUNNING", "PAUSED", 4L, now.minusMinutes(30), now.minusMinutes(41));
        insertRun("tsk_wait_approval", "RUNNING", "WAITING_APPROVAL", 2L, now.minusSeconds(30), now.minusMinutes(42));

        List<TaskRun> runnable = taskRunMapper.selectRunnable(now, 8);
        assertFalse(containsRun(runnable, "tsk_wait_clarify"),
                "WAITING_CLARIFICATION 是等人补授权的挂起态，不能被调度器反复抢占");
        assertFalse(containsRun(runnable, "tsk_wait_paused"),
                "PAUSED 是用户主动暂停，不能被调度器抢占");
        assertTrue(containsRun(runnable, "tsk_wait_approval"),
                "WAITING_APPROVAL 需要周期重查审批结果，应保留在候选里");

        assertEquals(0, taskRunMapper.acquireLease("tsk_wait_clarify", 9L, "node-it", now.plusSeconds(60), now),
                "SQL 层也必须拒绝 WAITING_CLARIFICATION");
        assertEquals(0, taskRunMapper.acquireLease("tsk_wait_paused", 4L, "node-it", now.plusSeconds(60), now),
                "SQL 层也必须拒绝 PAUSED");
        assertEquals(1, taskRunMapper.acquireLease("tsk_wait_approval", 2L, "node-it", now.plusSeconds(60), now));
    }

    // ==================================================================
    // 7. 僵尸任务不导致队列饥饿（上一轮：9 个僵尸占满 LIMIT 8）
    // ==================================================================

    @Test
    @DisplayName("9 个僵尸挂起任务占不满批次：新 QUEUED 任务仍被优先领取")
    void zombiesDoNotStarveTheQueue() {
        LocalDateTime now = utcNow();

        // 9 个"老"僵尸：WAITING_APPROVAL + 租约过期（每 4s 会被重查一次的那种）
        for (int i = 0; i < 9; i++) {
            insertRun("tsk_zombie_appr_" + i, "RUNNING", "WAITING_APPROVAL", 5L,
                    now.minusSeconds(10), now.minusMinutes(30 - i));
        }
        // 9 个永久挂起（等人补授权 / 人工暂停）
        for (int i = 0; i < 9; i++) {
            insertRun("tsk_zombie_clarify_" + i, "RUNNING", "WAITING_CLARIFICATION", 5L,
                    now.minusSeconds(10), now.minusMinutes(30 - i));
        }
        // 新入队的正常任务（created_at 最新）
        insertRun("tsk_fresh_queued", "QUEUED", null, 0L, null, now);

        List<TaskRun> batch = taskRunMapper.selectRunnable(now, 8);
        assertTrue(batch.size() <= 8, "批次不得超过 LIMIT 8");
        assertTrue(containsRun(batch, "tsk_fresh_queued"),
                "9 个僵尸占满批次会让新任务饿死：QUEUED 必须优先进入批次");
        assertEquals("tsk_fresh_queued", batch.get(0).getTaskRunId(),
                "QUEUED 应排在批次最前（ORDER BY CASE WHEN status='QUEUED' THEN 0 ELSE 1 END）");
        for (TaskRun run : batch) {
            assertFalse(run.getTaskRunId().startsWith("tsk_zombie_clarify_"),
                    "WAITING_CLARIFICATION 永远不能出现在批次里");
        }
    }

    // ==================================================================
    // 任务 A：通知投递 / 去重 / 补投（DB 级）
    // ==================================================================

    @Test
    @DisplayName("终态任务自动投递一条通知，重复扫描不重复写，并推进 notification_delivered_at")
    void terminalNotificationIsDeliveredOnceAndMarked() {
        LocalDateTime now = utcNow();
        insertRun("tsk_ntf_ok", "SUCCEEDED", null, 0L, null, now.minusMinutes(1));

        assertEquals(1, notificationService.sweep(), "第一轮补投应写入 1 条通知");
        assertEquals(1, countNotifications("task:tsk_ntf_ok:SUCCEEDED"));
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT source_type, source_id, title, summary, is_read FROM ws_notification "
                        + "WHERE owner_id = ? AND dedupe_key = ?", OWNER, "task:tsk_ntf_ok:SUCCEEDED");
        assertEquals("TASK", row.get("source_type"));
        assertEquals("tsk_ntf_ok", row.get("source_id"));
        assertEquals("任务执行成功", row.get("title"));
        assertEquals(Boolean.FALSE, toBool(row.get("is_read")));
        assertNotNull(selectDeliveredAt("tsk_ntf_ok"), "终态通知送达后必须推进 notification_delivered_at");

        assertEquals(0, notificationService.sweep(), "第二轮扫描不应再写（已终态且已送达）");
        assertEquals(1, countNotifications("task:tsk_ntf_ok:SUCCEEDED"));
    }

    @Test
    @DisplayName("挂起态通知不推进终态标记：先 WAITING_APPROVAL 后 SUCCEEDED 会收到两条通知")
    void waitingNotificationDoesNotBlockTerminalNotification() {
        LocalDateTime now = utcNow();
        insertRun("tsk_ntf_two", "RUNNING", "WAITING_APPROVAL", 1L, now.minusSeconds(5), now.minusMinutes(2));

        assertEquals(1, notificationService.sweep());
        assertEquals(1, countNotifications("task:tsk_ntf_two:WAITING_APPROVAL"));
        assertNull(selectDeliveredAt("tsk_ntf_two"),
                "挂起态不能推进 notification_delivered_at，否则终态通知会永远丢失");

        // 用户批准 → 任务执行完成
        jdbc.update("UPDATE task_run SET status='SUCCEEDED', sub_status=NULL WHERE task_run_id='tsk_ntf_two'");
        assertEquals(1, notificationService.sweep());
        assertEquals(1, countNotifications("task:tsk_ntf_two:SUCCEEDED"));
        assertEquals(2, countNotificationsBySource("tsk_ntf_two"), "同一任务两个不同事件各一条通知");
        assertNotNull(selectDeliveredAt("tsk_ntf_two"));
    }

    @Test
    @DisplayName("补投基于 DB 状态：即使 delivered_at 丢失（重启/崩溃），也不会重复写通知")
    void backfillIsIdempotentWhenDeliveredFlagIsLost() {
        LocalDateTime now = utcNow();
        insertRun("tsk_ntf_retry", "FAILED", null, 0L, null, now.minusMinutes(1));
        jdbc.update("UPDATE task_run SET error_code='INTERNAL_ERROR' WHERE task_run_id='tsk_ntf_retry'");

        assertEquals(1, notificationService.sweep());
        assertEquals(1, countNotifications("task:tsk_ntf_retry:FAILED"));

        // 模拟"通知已写库但 delivered_at 因崩溃回滚/异常未落"：清掉标记再补投
        jdbc.update("UPDATE task_run SET notification_delivered_at = NULL WHERE task_run_id='tsk_ntf_retry'");
        notificationService.sweep();
        assertEquals(1, countNotifications("task:tsk_ntf_retry:FAILED"),
                "唯一键 (owner_id, dedupe_key) 保证同一事件永远只有一条");
        assertNotNull(selectDeliveredAt("tsk_ntf_retry"), "补投成功后应重新收敛标记");
    }

    @Test
    @DisplayName("ws_notification 的 owner+dedupe 唯一键真实生效（并发写入的最后一道防线）")
    void duplicateDedupeKeyIsRejectedByUniqueIndex() {
        insertNotification("ntf_it_1", "task:tsk_dup:SUCCEEDED");
        assertThrows(DataIntegrityViolationException.class,
                () -> insertNotification("ntf_it_2", "task:tsk_dup:SUCCEEDED"),
                "同一 owner + dedupe_key 的第二条插入必须被唯一键拒绝");
    }

    @Test
    @DisplayName("通知中心只返回本人通知，全部已读只影响本人")
    void notificationsAreOwnerScoped() {
        insertNotification("ntf_it_a", "task:tsk_a:SUCCEEDED");
        jdbc.update("UPDATE ws_notification SET is_read = 1 WHERE notification_id = 'ntf_it_a'");
        jdbc.update("INSERT INTO ws_notification (notification_id, owner_id, dedupe_key, source_type, source_id, "
                        + "title, summary, is_read, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                "ntf_it_b", "usr_demo_bob", "task:tsk_b:SUCCEEDED", "TASK", "tsk_b",
                "任务执行成功", "bob 的通知", false, ts(utcNow()), ts(utcNow()));

        Map<String, Object> page = notificationService.listNotifications(OWNER, null, 20);
        String json = page.get("items").toString();
        assertTrue(json.contains("ntf_it_a"));
        assertFalse(json.contains("ntf_it_b"), "不得把别人的通知混进来");

        int updated = notificationService.markAllRead(OWNER);
        assertEquals(0, updated, "本人只有一条且已读，不应再更新");
        assertEquals(0, notificationService.unreadCount(OWNER));
    }

    // ==================================================================
    // helpers
    // ==================================================================

    private void insertRun(String id, String status, String subStatus, long leaseVersion,
                           LocalDateTime leaseExpiresAt, LocalDateTime createdAt) {
        jdbc.update("INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, "
                        + "lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                id, OWNER, "MANUAL", status, subStatus, leaseVersion,
                ts(leaseExpiresAt), "[]", "trc_it", ts(createdAt), ts(createdAt));
    }

    private void insertNotification(String id, String dedupeKey) {
        LocalDateTime now = utcNow();
        jdbc.update("INSERT INTO ws_notification (notification_id, owner_id, dedupe_key, source_type, "
                        + "source_id, title, summary, is_read, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                id, OWNER, dedupeKey, "TASK", "tsk_dup", "任务执行成功", "重复投递测试", false, ts(now), ts(now));
    }

    private int countNotifications(String dedupeKey) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ws_notification WHERE owner_id = ? AND dedupe_key = ?",
                Integer.class, OWNER, dedupeKey);
        return count == null ? 0 : count;
    }

    private int countNotificationsBySource(String taskRunId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ws_notification WHERE owner_id = ? AND source_id = ?",
                Integer.class, OWNER, taskRunId);
        return count == null ? 0 : count;
    }

    private LocalDateTime selectDeliveredAt(String taskRunId) {
        return jdbc.queryForObject("SELECT notification_delivered_at FROM task_run WHERE task_run_id = ?",
                LocalDateTime.class, taskRunId);
    }

    private static boolean containsRun(List<TaskRun> runs, String id) {
        return runs.stream().anyMatch(run -> id.equals(run.getTaskRunId()));
    }

    private static Object toBool(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        return value instanceof Number n && n.intValue() != 0;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static java.sql.Timestamp ts(LocalDateTime value) {
        return value == null ? null : java.sql.Timestamp.valueOf(value);
    }
}
