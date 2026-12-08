package com.xiaozhaios.memory;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.memory.dto.MemoryCreateRequest;
import com.xiaozhaios.memory.dto.MemoryEntryView;
import com.xiaozhaios.memory.dto.MemoryPatchRequest;
import com.xiaozhaios.memory.entity.MemEntry;
import com.xiaozhaios.memory.entity.MemUsageLog;
import com.xiaozhaios.memory.mapper.MemEntryMapper;
import com.xiaozhaios.memory.mapper.MemUsageLogMapper;
import com.xiaozhaios.memory.service.MemoryService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 长期记忆的冲突 / 新旧替代 / 来源可信度 / 外发闸门单测（Mockito，不连数据库）。
 *
 * <p>覆盖验收点：AC-MEM-004（新旧更新 + 按有效期可解释）、
 * AC-MEM-005（撤回外发授权后不再外发），以及本轮补充的
 * 「模型推断不得自动确认为用户事实」不变量。</p>
 */
class MemoryConflictTest {

    private static final String OWNER = "usr_alice";

    private MemEntryMapper entryMapper;
    private MemUsageLogMapper usageLogMapper;
    private MemoryService service;

    /**
     * MyBatis-Plus 的 Lambda 列名解析依赖 {@code TableInfo} 缓存。
     * 纯 Mockito 单测不启动 MyBatis，必须显式登记实体元数据，
     * 否则 {@code LambdaUpdateWrapper} 解析 {@code MemEntry::getValidTo} 时会抛
     * "can not find lambda cache for this entity"。
     */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, MemEntry.class);
    }

    @BeforeEach
    void setUp() {
        entryMapper = mock(MemEntryMapper.class);
        usageLogMapper = mock(MemUsageLogMapper.class);
        service = new MemoryService(entryMapper, usageLogMapper);
        lenient().when(entryMapper.insert(any(MemEntry.class))).thenReturn(1);
        lenient().when(usageLogMapper.insert(any(MemUsageLog.class))).thenReturn(1);
        lenient().when(entryMapper.selectList(any(Wrapper.class))).thenReturn(new ArrayList<>());
        lenient().when(entryMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
    }

    // ------------------------------------------------------------------
    // 创建与来源可信度
    // ------------------------------------------------------------------

    @Test
    @DisplayName("创建：用户明确事实 + confirmed=true → CONFIRMED，高可信度，并写 CREATED 使用日志")
    void createExplicitConfirmedMemory() {
        MemoryEntryView view = service.create(OWNER, new MemoryCreateRequest(
                "FACT", "home_city", "GLOBAL", "住在杭州", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));

        assertEquals("CONFIRMED", view.status());
        assertEquals("USER_EXPLICIT", view.statementType());
        MemEntry saved = capturedInsert();
        assertEquals(0, new BigDecimal("0.950").compareTo(saved.getConfidence()));
        assertEquals(Boolean.FALSE, saved.getIsSensitive());
        assertEquals("CREATED", capturedUsagePurposes().get(0));
    }

    @Test
    @DisplayName("创建：模型推断即使 confirmed=true 也只能是 CANDIDATE（不得当成用户事实）")
    void modelInferredNeverAutoConfirmed() {
        MemoryEntryView view = service.create(OWNER, new MemoryCreateRequest(
                "PREFERENCE", "favorite_drink", "GLOBAL", "用户可能喜欢红茶", true, false,
                "MODEL_INFERRED", "CHAT", "msg_1", null, null));

        assertEquals("CANDIDATE", view.status());
        assertEquals("MODEL_INFERRED", view.statementType());
        MemEntry saved = capturedInsert();
        assertEquals(0, new BigDecimal("0.450").compareTo(saved.getConfidence()),
                "模型推断的可信度必须低于用户明确事实");
    }

    @Test
    @DisplayName("创建：未确认猜测可信度最低")
    void unconfirmedGuessHasLowestConfidence() {
        service.create(OWNER, new MemoryCreateRequest(
                "FACT", "maybe_city", "GLOBAL", "也许住在南京", false, false,
                "UNCONFIRMED_GUESS", "CHAT", null, null, null));
        MemEntry saved = capturedInsert();
        assertEquals(0, new BigDecimal("0.250").compareTo(saved.getConfidence()));
        assertEquals("CANDIDATE", saved.getStatus());
    }

    @Test
    @DisplayName("创建：HEALTH/FINANCE 自动标记敏感，且默认不外发")
    void sensitiveCategoriesAreFlaggedAndNotSent() {
        service.create(OWNER, new MemoryCreateRequest(
                "HEALTH", "allergy", "GLOBAL", "对花生过敏", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));
        MemEntry saved = capturedInsert();
        assertEquals(Boolean.TRUE, saved.getIsSensitive());
        assertEquals(Boolean.FALSE, saved.getAllowExternalSend());
    }

    @Test
    @DisplayName("创建：同 topicKey 已有不同内容的 CONFIRMED → 新值进 CONFLICT_PENDING（冲突检测）")
    void conflictingValueGoesPending() {
        MemEntry existing = confirmedEntry("mem_old", "home_city", "住在杭州");
        when(entryMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existing));
        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(existing);

        MemoryEntryView view = service.create(OWNER, new MemoryCreateRequest(
                "FACT", "home_city", "GLOBAL", "搬到南京", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));

        assertEquals("CONFLICT_PENDING", view.status());
    }

    @Test
    @DisplayName("创建：同内容重复提交不算冲突（幂等）")
    void identicalValueIsNotAConflict() {
        MemEntry existing = confirmedEntry("mem_old", "home_city", "住在杭州");
        when(entryMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existing));

        MemoryEntryView view = service.create(OWNER, new MemoryCreateRequest(
                "FACT", "home_city", "GLOBAL", "住在杭州", true, false,
                "USER_EXPLICIT", "MANUAL", null, null, null));

        assertEquals("CONFIRMED", view.status());
    }

    // ------------------------------------------------------------------
    // 确认 / 新旧替代 + validTo
    // ------------------------------------------------------------------

    @Test
    @DisplayName("确认新值：旧值必须 SUPERSEDED 且写 validTo（历史按有效期可解释）")
    void confirmNewValueSupersedesOldWithValidTo() {
        MemEntry newValue = confirmedEntry("mem_new", "home_city", "搬到南京");
        newValue.setValidFrom(LocalDateTime.of(2026, 1, 1, 0, 0));
        newValue.setStatus("CANDIDATE");

        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(newValue);
        when(entryMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.patch(OWNER, "mem_new", new MemoryPatchRequest(
                1L, null, "CONFIRM", null, null, null, null));

        String supersedeSql = capturedSetClauses().stream()
                .filter(sql -> sql.contains("SUPERSEDED"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("确认新值必须产生一次「关闭旧值」的更新"));
        assertTrue(supersedeSql.contains("valid_to"),
                "关闭旧值必须同时写 valid_to，否则历史有效期缺右端点：" + supersedeSql);
        assertTrue(supersedeSql.contains("replaced_by_memory_id"),
                "关闭旧值必须回指新值，保证可追溯：" + supersedeSql);
    }

    @Test
    @DisplayName("SUPERSEDE 动作：本条置 SUPERSEDED 并写 validTo 与 replacedBy")
    void supersedeActionSetsValidTo() {
        MemEntry current = confirmedEntry("mem_old", "home_city", "住在杭州");
        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(current);
        when(entryMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        MemoryEntryView view = service.patch(OWNER, "mem_old", new MemoryPatchRequest(
                1L, null, "SUPERSEDE", "mem_new", null, null, null));

        assertNotNull(view);
        String setSql = capturedSetClauses().stream()
                .filter(sql -> sql.contains("SUPERSEDED"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("SUPERSEDE 必须产生更新"));
        assertTrue(setSql.contains("valid_to"), "SUPERSEDE 必须写有效期终点：" + setSql);
        assertTrue(capturedUsagePurposes().contains("SUPERSEDE"), "替代动作必须留下使用日志");
    }

    @Test
    @DisplayName("人工修正 CORRECT：来源升为 USER_EXPLICIT、可信度抬高、清空过期时间")
    void correctPromotesProvenance() {
        MemEntry current = confirmedEntry("mem_1", "home_city", "住在杭州");
        current.setStatementType("MODEL_INFERRED");
        current.setValidTo(LocalDateTime.of(2020, 1, 1, 0, 0));
        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(current);
        when(entryMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.patch(OWNER, "mem_1", new MemoryPatchRequest(
                1L, "住在南京", "CORRECT", null, null, null, null));

        String setSql = capturedSetClauses().stream()
                .filter(sql -> sql.contains("statement_type"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("CORRECT 必须更新来源字段"));
        assertTrue(setSql.contains("USER_EXPLICIT"), "人工修正后来源必须升级：" + setSql);
        assertTrue(capturedUsagePurposes().contains("CORRECT"));
    }

    @Test
    @DisplayName("撤销：置 REVOKED、关外发、写 REVOCATION 日志")
    void revokeClosesExternalSend() {
        MemEntry current = confirmedEntry("mem_1", "home_city", "住在杭州");
        current.setAllowExternalSend(true);
        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(current);
        when(entryMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.revoke(OWNER, "mem_1", 1L);

        String setSql = capturedSetClauses().stream()
                .filter(sql -> sql.contains("REVOKED"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("撤销必须置 REVOKED"));
        assertTrue(setSql.contains("allow_external_send"), "撤销必须同时关闭外发");
        assertTrue(capturedUsagePurposes().contains("REVOCATION"));
    }

    @Test
    @DisplayName("确认：CONFLICT_PENDING 的裁决值被确认时，同样要关闭同键旧值（否则两条同时注入）")
    void confirmingPendingConflictSupersedesPreviousValue() {
        MemEntry pending = confirmedEntry("mem_pending", "home_city", "搬到南京");
        pending.setStatus("CONFLICT_PENDING");
        pending.setValidFrom(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(pending);
        when(entryMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.patch(OWNER, "mem_pending", new MemoryPatchRequest(
                1L, null, "CONFIRM", null, null, null, null));

        String supersedeSql = capturedSetClauses().stream()
                .filter(sql -> sql.contains("SUPERSEDED"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "确认待裁决的冲突值必须同时关闭旧值，否则两条会一起被注入提示词"));
        assertTrue(supersedeSql.contains("valid_to"));
        assertTrue(supersedeSql.contains("replaced_by_memory_id"));
    }

    @Test
    @DisplayName("乐观锁：版本不符 → VERSION_CONFLICT，不写入")
    void staleVersionRejected() {        MemEntry current = confirmedEntry("mem_1", "home_city", "住在杭州");
        current.setVersion(3L);
        when(entryMapper.selectOne(any(Wrapper.class))).thenReturn(current);

        BizException ex = assertThrows(BizException.class,
                () -> service.revoke(OWNER, "mem_1", 1L));
        assertEquals(ErrorCode.VERSION_CONFLICT, ex.getErrorCode());
    }

    // ------------------------------------------------------------------
    // 外发闸门
    // ------------------------------------------------------------------

    @Test
    @DisplayName("外发闸门：未授权外发的记忆不进入外部模型上下文")
    void externalSendGateFiltersUnauthorized() {
        MemEntry allowed = confirmedEntry("mem_ok", "city", "住在杭州");
        allowed.setAllowExternalSend(true);
        MemEntry denied = confirmedEntry("mem_no", "salary", "月薪 3 万");
        denied.setAllowExternalSend(false);
        denied.setIsSensitive(true);
        when(entryMapper.selectList(any(Wrapper.class)))
                .thenReturn(new ArrayList<>(List.of(allowed, denied)));

        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_1", "我住哪", true, 10);

        assertTrue(context.memoryIds().contains("mem_ok"));
        assertFalse(context.memoryIds().contains("mem_no"),
                "未授权外发的敏感记忆绝不能进入外部模型上下文");
    }

    @Test
    @DisplayName("注入闸门：内部（Mock）模型可用未授权外发的记忆，但仍只挑 CONFIRMED")
    void localContextCanUseNonExternalMemory() {
        MemEntry local = confirmedEntry("mem_local", "city", "住在杭州");
        local.setAllowExternalSend(false);
        when(entryMapper.selectList(any(Wrapper.class)))
                .thenReturn(new ArrayList<>(List.of(local)));

        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_1", null, false, 10);

        assertTrue(context.memoryIds().contains("mem_local"));
        assertTrue(capturedUsagePurposes().contains("PROMPT_INJECTION"));
    }

    @Test
    @DisplayName("注入：提示词行要带来源与可信度，源类型为空时退回只给正文")
    void promptLineCarriesProvenance() {
        MemEntry explicit = confirmedEntry("mem_1", "city", "住在杭州");
        explicit.setSourceType("MANUAL");
        explicit.setValidFrom(LocalDateTime.of(2025, 1, 1, 0, 0));
        String line = MemoryService.promptLine(explicit);
        assertTrue(line.contains("来源=MANUAL"), line);
        assertTrue(line.contains("可信度=0.95"), line);
        assertTrue(line.contains("自=2025-01-01"), line);
        assertTrue(line.endsWith("住在杭州"), line);

        MemEntry noSource = confirmedEntry("mem_2", "city", "老格式数据");
        noSource.setSourceType(null);
        assertEquals("- [FACT] 老格式数据", MemoryService.promptLine(noSource));
    }

    @Test
    @DisplayName("注入：上下文里的提示词行必须带来源与可信度")
    void promptContextLinesCarryProvenance() {
        MemEntry row = confirmedEntry("mem_1", "city", "住在杭州");
        when(entryMapper.selectList(any(Wrapper.class)))
                .thenReturn(new ArrayList<>(List.of(row)));

        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_1", null, false, 10);

        assertEquals(1, context.promptLines().size());
        String line = context.promptLines().get(0);
        assertTrue(line.contains("来源=MANUAL"), "注入行必须说明来源：" + line);
        assertTrue(line.contains("可信度=0.95"), "注入行必须带可信度：" + line);
        assertTrue(line.contains("住在杭州"));
    }

    @Test
    @DisplayName("兜底：库中仍可能存在多条同键 CONFIRMED（历史数据）→ 只注入最新一条")
    void duplicateConfirmedRowsInjectOnlyLatest() {
        MemEntry old = confirmedEntry("mem_old", "home_city", "住在杭州");
        old.setUpdatedAt(LocalDateTime.of(2025, 1, 1, 0, 0));
        MemEntry latest = confirmedEntry("mem_new", "home_city", "搬到南京");
        latest.setUpdatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(entryMapper.selectList(any(Wrapper.class)))
                .thenReturn(new ArrayList<>(List.of(old, latest)));

        MemoryService.PromptMemoryContext context =
                service.composePromptContext(OWNER, "msg_1", null, false, 10);

        assertEquals(List.of("mem_new"), context.memoryIds(),
                "同一 topicKey 只能有一条 CONFIRMED 参与注入，否则模型拿到自相矛盾的上下文");
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private MemEntry capturedInsert() {
        ArgumentCaptor<MemEntry> captor = ArgumentCaptor.forClass(MemEntry.class);
        verify(entryMapper, atLeastOnce()).insert(captor.capture());
        return captor.getAllValues().get(captor.getAllValues().size() - 1);
    }

    /** 捕获所有 update 的 SET 子句（列名 + 参数值），用于断言到底改了什么列。 */
    private List<String> capturedSetClauses() {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(entryMapper, atLeastOnce()).update(any(), captor.capture());
        List<String> clauses = new ArrayList<>();
        for (Wrapper<?> wrapper : captor.getAllValues()) {
            if (wrapper instanceof LambdaUpdateWrapper<?> updateWrapper) {
                clauses.add(updateWrapper.getSqlSet() + " :: "
                        + updateWrapper.getParamNameValuePairs());
            }
        }
        return clauses;
    }

    private List<String> capturedUsagePurposes() {
        ArgumentCaptor<MemUsageLog> captor = ArgumentCaptor.forClass(MemUsageLog.class);
        verify(usageLogMapper, atLeastOnce()).insert(captor.capture());
        List<String> purposes = new ArrayList<>();
        for (MemUsageLog log : captor.getAllValues()) {
            purposes.add(log.getPurpose());
        }
        return purposes;
    }

    private static MemEntry confirmedEntry(String id, String topicKey, String content) {
        MemEntry entry = new MemEntry();
        entry.setMemoryId(id);
        entry.setOwnerId(OWNER);
        entry.setCategory("FACT");
        entry.setTopicKey(topicKey);
        entry.setScope("GLOBAL");
        entry.setContentText(content);
        entry.setStatementType("USER_EXPLICIT");
        entry.setStatus("CONFIRMED");
        entry.setIsSensitive(false);
        entry.setAllowExternalSend(false);
        entry.setConfidence(new BigDecimal("0.950"));
        entry.setImportance(3);
        entry.setValidFrom(LocalDateTime.of(2025, 1, 1, 0, 0));
        entry.setVersion(1L);
        entry.setSourceType("MANUAL");
        entry.setCreatedAt(LocalDateTime.now());
        entry.setUpdatedAt(LocalDateTime.now());
        return entry;
    }
}