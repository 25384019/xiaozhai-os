package com.xiaozhaios.memory;

import com.xiaozhaios.memory.dto.MemoryCreateRequest;
import com.xiaozhaios.memory.dto.MemoryEntryView;
import com.xiaozhaios.memory.dto.MemoryPatchRequest;
import com.xiaozhaios.memory.service.MemoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 长期记忆「有效期 / 冲突裁决 / 跨 scope」的真实数据库集成验证。
 *
 * <p>为什么需要这个类：{@code MemoryConflictTest} 用 Mockito 桩住 Mapper，
 * 其中「已过期旧值不算冲突」是把 {@code selectList} 直接桩成空列表来模拟 SQL 过滤，
 * 于是无论生产 SQL 有没有 {@code valid_to} 谓词，测试都会通过——这是假绿。
 * 本类改用真实 MyBatis-Plus Mapper + 真实 MySQL（127.0.0.1:3307 独立 schema
 * {@code xiaozhaios_p0nv_prov}），断言数据库里的真实行与真实 SQL 结果。</p>
 *
 * <p>默认整类跳过（{@code -Dxiaozhai.it.p0verify=true} 才运行）。
 * 只操作本类独立的 owner 数据，不连共享库、不碰 8080。</p>
 */
@EnabledIfSystemProperty(named = "xiaozhai.it.p0verify", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        // 独立验证实例（root 空口令）；与服务端 application.yml 默认的 root/root 不同，必须显式覆盖。
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_p0nv_prov"
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"
                + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                + "&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root",
        "spring.datasource.password=",
        "xiaozhai.task.scan-interval-ms=3600000",
        "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.storage.root-dir=./target/it-mem-expiry-storage",
        "xiaozhai.kb.vector.enabled=false"
})
class MemoryExpiryConflictIT {

    /** 本类专属 owner：所有数据按它隔离，前后置清理只删自己的行。 */
    private static final String OWNER = "usr_mem_it_p0verify";

    @Autowired
    private MemoryService service;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetOwnerData() {
        jdbc.update("DELETE FROM mem_usage_log WHERE owner_id = ?", OWNER);
        jdbc.update("DELETE FROM mem_entry WHERE owner_id = ?", OWNER);
    }

    // ------------------------------------------------------------------
    // 1. 过期同键：真实 SQL 谓词是否参与冲突检测
    // ------------------------------------------------------------------

    @Test
    @DisplayName("真实库：同 topicKey 的旧值已过期 → 新值不应被判为冲突（当前 SQL 无 valid_to 谓词即 RED）")
    void expiredSameKeyDoesNotBlockNewValue() {
        String key = uniqueKey("home_city");
        LocalDateTime past = LocalDateTime.now(ZoneOffset.UTC).minusDays(30);

        // 旧值：曾经有效，30 天前已失效
        MemoryEntryView oldValue = service.create(OWNER, new MemoryCreateRequest(
                "FACT", key, "GLOBAL", "住在杭州", true, false,
                "USER_EXPLICIT", "MANUAL", null, past.minusDays(10), past));
        assertEquals("CONFIRMED", oldValue.status());

        // 新值：同键、同 scope、不同内容
        MemoryEntryView newValue = service.create(OWNER, new MemoryCreateRequest(
                "FACT", key, "GLOBAL", "搬到南京", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));

        String dbStatus = jdbc.queryForObject(
                "SELECT status FROM mem_entry WHERE memory_id = ?", String.class, newValue.memoryId());
        System.out.println("OBSERVE EXPIRY-CONFLICT => oldStatus=" + oldValue.status()
                + " oldValidTo=" + past + " newStatus=" + newValue.status()
                + " newDbStatus=" + dbStatus);

        assertEquals("CONFIRMED", newValue.status(),
                "旧值 valid_to 已过期后，新值应直接生效；不应被过期记录卡进 CONFLICT_PENDING");
    }

    @Test
    @DisplayName("真实库：已过期的 CONFIRMED 不进入提示词上下文，未过期的才进入")
    void expiredConfirmedIsNotInjected() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        insertRaw("mem_exp", "city", "旧城市：杭州", "CONFIRMED",
                now.minusDays(60), now.minusDays(30), now.minusDays(60));
        insertRaw("mem_live", "city_live", "现城市：南京", "CONFIRMED",
                now.minusDays(1), null, now.minusDays(1));

        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_mem_it", null, false, 10);

        System.out.println("OBSERVE EXPIRY-INJECT => injected=" + context.memoryIds());
        assertEquals(List.of("mem_live"), context.memoryIds(),
                "valid_to 已过期的 CONFIRMED 必须被真实 SQL 过滤掉");
    }

    // ------------------------------------------------------------------
    // 2. CONFIRM 待裁决值
    // ------------------------------------------------------------------

    @Test
    @DisplayName("真实库：CONFIRM 待裁决值后，旧值 SUPERSEDED + valid_to 落库，注入只剩一条")
    void confirmPendingValueSupersedesOldInRealDb() {
        String key = uniqueKey("home_city");
        MemoryEntryView oldValue = service.create(OWNER, new MemoryCreateRequest(
                "FACT", key, "GLOBAL", "住在杭州", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));
        MemoryEntryView pending = service.create(OWNER, new MemoryCreateRequest(
                "FACT", key, "GLOBAL", "搬到南京", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));
        assertEquals("CONFLICT_PENDING", pending.status(), "同键不同内容必须先进待裁决");

        service.patch(OWNER, pending.memoryId(), new MemoryPatchRequest(
                pending.version(), null, "CONFIRM", null, null, null, null));

        Map<String, Object> oldRow = jdbc.queryForMap(
                "SELECT status, valid_to, replaced_by_memory_id FROM mem_entry WHERE memory_id = ?",
                oldValue.memoryId());
        String pendingStatus = jdbc.queryForObject(
                "SELECT status FROM mem_entry WHERE memory_id = ?", String.class, pending.memoryId());
        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_mem_it", null, false, 10);

        System.out.println("OBSERVE CONFIRM-PENDING => oldStatus=" + oldRow.get("status")
                + " oldValidTo=" + oldRow.get("valid_to")
                + " replacedBy=" + oldRow.get("replaced_by_memory_id")
                + " pendingStatus=" + pendingStatus + " injected=" + context.memoryIds());

        assertEquals("SUPERSEDED", oldRow.get("status"), "确认新值必须关闭同键旧值");
        assertNotNull(oldRow.get("valid_to"), "被替代的旧值必须写有效期终点");
        assertEquals(pending.memoryId(), oldRow.get("replaced_by_memory_id"));
        assertEquals("CONFIRMED", pendingStatus);
        assertEquals(List.of(pending.memoryId()), context.memoryIds(),
                "同一 topicKey 只允许一条 CONFIRMED 被注入");
    }

    // ------------------------------------------------------------------
    // 3. 跨 scope
    // ------------------------------------------------------------------

    @Test
    @DisplayName("真实库：不同 scope 的同键值互不冲突；CONFIRM 只作废同 scope 旧值")
    void crossScopeFactsAreIndependent() {
        String key = uniqueKey("favorite_tea");
        MemoryEntryView global = service.create(OWNER, new MemoryCreateRequest(
                "PREFERENCE", key, "GLOBAL", "喜欢绿茶", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));
        MemoryEntryView project = service.create(OWNER, new MemoryCreateRequest(
                "PREFERENCE", key, "PROJECT_A", "喜欢红茶", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));

        assertEquals("CONFIRMED", global.status());
        assertEquals("CONFIRMED", project.status(),
                "不同 scope 是两条独立事实，不应互相判冲突");

        // 再次确认 PROJECT_A 那条：只会关闭同 scope 的旧值
        service.patch(OWNER, project.memoryId(), new MemoryPatchRequest(
                project.version(), null, "CONFIRM", null, null, null, null));

        String globalStatus = jdbc.queryForObject(
                "SELECT status FROM mem_entry WHERE memory_id = ?", String.class, global.memoryId());
        String projectStatus = jdbc.queryForObject(
                "SELECT status FROM mem_entry WHERE memory_id = ?", String.class, project.memoryId());
        System.out.println("OBSERVE CROSS-SCOPE => globalStatus=" + globalStatus
                + " projectStatus=" + projectStatus);

        assertEquals("CONFIRMED", globalStatus, "CONFIRM 不得跨 scope 作废其它作用域的有效事实");
        assertEquals("CONFIRMED", projectStatus);
    }

    // ------------------------------------------------------------------
    // 4. 历史脏数据兜底
    // ------------------------------------------------------------------

    @Test
    @DisplayName("真实库：同 topicKey 残留多条 CONFIRMED → 注入只取最新一条")
    void duplicateConfirmedRowsInjectOnlyLatest() {
        String key = uniqueKey("home_city");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        insertRaw("mem_dup_old", key, "住在杭州", "CONFIRMED", now.minusDays(20), null, now.minusDays(20));
        insertRaw("mem_dup_new", key, "搬到南京", "CONFIRMED", now.minusDays(10), null, now.minusDays(10));

        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_mem_it", null, false, 10);

        System.out.println("OBSERVE DUP-CONFIRMED => injected=" + context.memoryIds());
        assertEquals(List.of("mem_dup_new"), context.memoryIds(),
                "历史数据里同键多条 CONFIRMED 时，只注入最新一条，避免自相矛盾上下文");
    }

    @Test
    @DisplayName("真实库：跨 owner 的旧值不影响本 owner 的冲突判定")
    void otherOwnerDoesNotAffectConflict() {
        String key = uniqueKey("home_city");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO mem_entry (memory_id, owner_id, category, topic_key, scope, content_text,"
                        + " statement_type, status, is_sensitive, allow_external_send, confidence, importance,"
                        + " valid_from, valid_to, source_type, version, created_at, updated_at)"
                        + " VALUES (?, ?, 'FACT', ?, 'GLOBAL', ?, 'USER_EXPLICIT', 'CONFIRMED', 0, 0, 0.950, 3, ?, NULL, 'MANUAL', 1, ?, ?)",
                "mem_other_owner", "usr_mem_it_other", key, "别人的城市", now, now, now);

        MemoryEntryView mine = service.create(OWNER, new MemoryCreateRequest(
                "FACT", key, "GLOBAL", "我的城市", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));

        System.out.println("OBSERVE OWNER-ISOLATION => mineStatus=" + mine.status());
        assertEquals("CONFIRMED", mine.status(), "别的 owner 的同键记忆不应影响本 owner");
        assertNull(jdbc.queryForObject(
                "SELECT valid_to FROM mem_entry WHERE memory_id = ?", LocalDateTime.class, mine.memoryId()));
        jdbc.update("DELETE FROM mem_entry WHERE memory_id = ?", "mem_other_owner");
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private void insertRaw(String memoryId, String topicKey, String content, String status,
                           LocalDateTime validFrom, LocalDateTime validTo, LocalDateTime updatedAt) {
        jdbc.update("INSERT INTO mem_entry (memory_id, owner_id, category, topic_key, scope, content_text,"
                        + " statement_type, status, is_sensitive, allow_external_send, confidence, importance,"
                        + " valid_from, valid_to, source_type, version, created_at, updated_at)"
                        + " VALUES (?, ?, 'FACT', ?, 'GLOBAL', ?, 'USER_EXPLICIT', ?, 0, 0, 0.950, 3, ?, ?, 'MANUAL', 1, ?, ?)",
                memoryId, OWNER, topicKey, content, status, validFrom, validTo, updatedAt, updatedAt);
    }

    private static String uniqueKey(String base) {
        return base + "_" + UUID.randomUUID().toString().substring(0, 8);
    }
}
