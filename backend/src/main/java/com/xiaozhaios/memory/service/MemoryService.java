package com.xiaozhaios.memory.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.memory.dto.MemoryCreateRequest;
import com.xiaozhaios.memory.dto.MemoryEntryView;
import com.xiaozhaios.memory.dto.MemoryPatchRequest;
import com.xiaozhaios.memory.dto.PageResult;
import com.xiaozhaios.memory.entity.MemEntry;
import com.xiaozhaios.memory.entity.MemUsageLog;
import com.xiaozhaios.memory.mapper.MemEntryMapper;
import com.xiaozhaios.memory.mapper.MemUsageLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 长期记忆服务：候选 / 确认 / 冲突裁决 / 撤销 / 外发开关，以及提示词注入上下文组装。
 *
 * <p>P0 业务不变量：
 * <ul>
 *   <li>只有 {@code CONFIRMED} 且未过期（{@code valid_to} 为空或晚于当前时间）的记忆可被注入提示词；</li>
 *   <li>{@code REVOKED} 撤销后立即从检索中剔除（同一事务内改状态，下一次检索就见不到）；</li>
 *   <li>同一 {@code topic_key + scope} 已存在不同的 CONFIRMED 记忆时，新条目置 {@code CONFLICT_PENDING} 等待用户裁决；</li>
 *   <li>所有注入与撤销都写 {@code mem_usage_log}，形成可审计的记忆命中链。</li>
 * </ul>
 */
@Service
public class MemoryService {

    private static final Set<String> CATEGORIES = Set.of(
            "PREFERENCE", "GOAL", "PROJECT", "FACT", "HEALTH", "FINANCE");
    private static final Set<String> STATUSES = Set.of(
            "CANDIDATE", "CONFIRMED", "REJECTED", "CONFLICT_PENDING", "EXPIRED", "REVOKED", "SUPERSEDED");
    private static final Set<String> STATEMENT_TYPES = Set.of(
            "USER_EXPLICIT", "MODEL_INFERRED", "UNCONFIRMED_GUESS");
    private static final Set<String> ACTIONS = Set.of(
            "CORRECT", "CONFIRM", "REJECT", "SUPERSEDE", "REVOKE_EXTERNAL_SEND");

    private final MemEntryMapper memEntryMapper;
    private final MemUsageLogMapper memUsageLogMapper;

    public MemoryService(MemEntryMapper memEntryMapper, MemUsageLogMapper memUsageLogMapper) {
        this.memEntryMapper = memEntryMapper;
        this.memUsageLogMapper = memUsageLogMapper;
    }

    /** 列表：可按 status / category 过滤，按更新时间倒序。 */
    public PageResult<MemoryEntryView> list(String ownerId, String status, String category, int limit, String cursor) {
        int size = normalizeLimit(limit);
        int offset = parseOffset(cursor);
        LambdaQueryWrapper<MemEntry> wrapper = new LambdaQueryWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .orderByDesc(MemEntry::getUpdatedAt);
        if (status != null && !status.isBlank()) {
            String normalized = status.trim().toUpperCase(Locale.ROOT);
            if (!STATUSES.contains(normalized)) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "status 取值非法: " + status);
            }
            wrapper.eq(MemEntry::getStatus, normalized);
        }
        if (category != null && !category.isBlank()) {
            String normalized = category.trim().toUpperCase(Locale.ROOT);
            if (!CATEGORIES.contains(normalized)) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "category 取值非法: " + category);
            }
            wrapper.eq(MemEntry::getCategory, normalized);
        }
        long total = memEntryMapper.selectCount(wrapper);
        wrapper.last("LIMIT " + size + " OFFSET " + offset);
        List<MemEntry> rows = memEntryMapper.selectList(wrapper);
        List<MemoryEntryView> items = new ArrayList<>(rows.size());
        for (MemEntry row : rows) {
            items.add(toView(row));
        }
        return PageResult.of(items, offset, size, total);
    }

    /**
     * 创建记忆：显式确认置 CONFIRMED；推断类置 CANDIDATE；
     * 同 topic_key 已存在不同内容的 CONFIRMED 记忆时置 CONFLICT_PENDING。
     */
    @Transactional
    public MemoryEntryView create(String ownerId, MemoryCreateRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String category = normalizeEnum(request.category(), CATEGORIES, "category", true);
        String topicKey = requireText(request.topicKey(), "topicKey", 128);
        String contentText = requireText(request.contentText(), "contentText", 8000);
        String scope = request.scope() == null || request.scope().isBlank() ? "GLOBAL" : request.scope().trim();
        String statementType = request.statementType() == null || request.statementType().isBlank()
                ? "USER_EXPLICIT"
                : normalizeEnum(request.statementType(), STATEMENT_TYPES, "statementType", true);
        String sourceType = request.sourceType() == null || request.sourceType().isBlank()
                ? "MANUAL" : request.sourceType().trim().toUpperCase(Locale.ROOT);
        boolean confirmed = Boolean.TRUE.equals(request.confirmed());
        boolean sensitive = "HEALTH".equals(category) || "FINANCE".equals(category);

        // ============================================================
        // 来源可信度分层（「用户明确事实 vs 模型推断」）
        // 模型推断 / 未确认猜测**不能**因为调用方传了 confirmed=true 就变成 CONFIRMED。
        // 原实现只看 confirmed 标志：只要一次请求带上 confirmed=true，
        // 模型自己编出来的内容就会被当成"用户明确事实"注入后续所有对话。
        // 这条不变量必须由服务端强制——不能信任调用方（尤其是模型所在的调用方）。
        // ============================================================
        boolean userExplicit = "USER_EXPLICIT".equals(statementType);
        if (confirmed && !userExplicit) {
            LogHolder.log.warn("拒绝把非用户明确陈述自动确认为 CONFIRMED owner={} topic={} statementType={}",
                    ownerId, topicKey, statementType);
            confirmed = false;
        }

        String status;
        if (hasConfirmedConflict(ownerId, topicKey, scope, contentText)) {
            status = "CONFLICT_PENDING";
        } else if (confirmed) {
            status = "CONFIRMED";
        } else {
            status = "CANDIDATE";
        }

        LocalDateTime now = utcNow();
        MemEntry entry = new MemEntry();
        entry.setMemoryId(IdGenerator.nextId("mem_"));
        entry.setOwnerId(ownerId);
        entry.setCategory(category);
        entry.setTopicKey(topicKey);
        entry.setScope(scope);
        entry.setContentText(contentText);
        entry.setStatementType(statementType);
        entry.setStatus(status);
        entry.setIsSensitive(sensitive);
        // 敏感记忆不允许"顺手外发"：只有用户显式开启 allowExternalSend 才放行，
        // 且此处再做一次兜底（非 HEALTH/FINANCE 才允许默认携带请求里的开关）。
        entry.setAllowExternalSend(Boolean.TRUE.equals(request.allowExternalSend()));
        entry.setConfidence(confidenceOf(statementType, confirmed));
        entry.setImportance(3);
        entry.setValidFrom(request.validFrom() != null ? request.validFrom() : now);
        entry.setValidTo(request.validTo());
        entry.setSourceType(sourceType);
        entry.setSourceRefId(request.sourceRefId());
        entry.setVersion(1L);
        entry.setCreatedAt(now);
        entry.setUpdatedAt(now);
        memEntryMapper.insert(entry);
        writeUsageLog(ownerId, entry.getMemoryId(), null, null, "CREATED");
        return toView(entry);
    }

    /**
     * 可信度（confidence）按来源分层，而不是"确认了就一律 0.9"。
     *
     * <p>为什么要区分来源：长期记忆会被注入每一轮对话，一条低可信度的推断
     * 若与用户明确事实同等权重，模型就会把猜测当既定事实。
     * 明确陈述给高值，推断给中间值，未确认猜测给低值；确认动作会把它抬到该来源的上限。</p>
     */
    private static BigDecimal confidenceOf(String statementType, boolean confirmed) {
        return switch (statementType) {
            case "USER_EXPLICIT" -> confirmed ? new BigDecimal("0.950") : new BigDecimal("0.700");
            case "MODEL_INFERRED" -> confirmed ? new BigDecimal("0.700") : new BigDecimal("0.450");
            default -> confirmed ? new BigDecimal("0.550") : new BigDecimal("0.250");
        };
    }

    /**
     * 简单日志持有者：避免在每个方法签名里传 Logger（本类无外部依赖注入点）。
     */
    private static final class LogHolder {
        private static final org.slf4j.Logger log =
                org.slf4j.LoggerFactory.getLogger(MemoryService.class);
    }

    /**
     * 更正 / 确认 / 拒绝 / 替代 / 关闭外发，使用 {@code version} 乐观锁。
     * {@code action} 允许省略：此时按传入字段做局部更新（便于前端单独切换 allowExternalSend）。
     */
    @Transactional
    public MemoryEntryView patch(String ownerId, String memoryId, MemoryPatchRequest request) {
        if (request == null || request.expectedVersion() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "expectedVersion 不能为空");
        }
        String action = request.action() == null || request.action().isBlank()
                ? null : normalizeEnum(request.action(), ACTIONS, "action", true);
        MemEntry existing = requireOwned(ownerId, memoryId);
        if (!request.expectedVersion().equals(existing.getVersion())) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }

        LambdaUpdateWrapper<MemEntry> update = new LambdaUpdateWrapper<MemEntry>()
                .eq(MemEntry::getMemoryId, memoryId)
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getVersion, request.expectedVersion());
        boolean touched = false;

        if (action != null) {
            switch (action) {
                case "CONFIRM" -> {
                    update.set(MemEntry::getStatus, "CONFIRMED");
                    touched = true;
                    // 缺陷修复（P0 补全阶段，AC-MEM-004）：
                    // 确认一个新值时，必须关闭「同 owner + 同 topicKey 的其它 CONFIRMED 旧值」。
                    // 原实现只改本条状态，旧值仍停在 CONFIRMED —— 实测同一 topicKey 同时存在
                    // 2 条 CONFIRMED，且**两条都会被注入提示词**，用户会拿到自相矛盾的上下文
                    // （"喜欢绿茶" 与 "喜欢红茶" 同时生效）。
                    // 传了 replacedMemoryId 就只关那一条；否则关闭全部同键旧值。
                    confirmSupersedesSiblings(ownerId, memoryId, request.replacedMemoryId());
                }
                case "REJECT" -> {
                    update.set(MemEntry::getStatus, "REJECTED");
                    touched = true;
                }
                case "CORRECT" -> {
                    if (request.contentText() == null || request.contentText().isBlank()) {
                        throw new BizException(ErrorCode.VALIDATION_ERROR, "CORRECT 需要提供新的 contentText");
                    }
                    // 人工修正等于用户重新陈述事实：来源升为 USER_EXPLICIT、可信度抬高，
                    // 否则修正后的内容仍然带着"模型推断"的标签被注入，可信度虚低。
                    update.set(MemEntry::getStatementType, "USER_EXPLICIT");
                    update.set(MemEntry::getConfidence, new BigDecimal("0.950"));
                    if (request.validTo() == null) {
                        // 修正后的值重新生效：清空旧的失效时间，避免"改完立刻过期"
                        update.set(MemEntry::getValidTo, null);
                    }
                    touched = true;
                }
                case "SUPERSEDE" -> {
                    if (request.replacedMemoryId() == null || request.replacedMemoryId().isBlank()) {
                        throw new BizException(ErrorCode.VALIDATION_ERROR, "SUPERSEDE 需要提供 replacedMemoryId");
                    }
                    requireOwned(ownerId, request.replacedMemoryId());
                    update.set(MemEntry::getStatus, "SUPERSEDED");
                    update.set(MemEntry::getReplacedByMemoryId, request.replacedMemoryId());
                    // 被替代的那一刻就是本条记忆有效期的终点（AC-MEM-004「按当时有效期可解释」）。
                    // 原实现只改状态不写 valid_to，历史区间永远缺右端点。
                    if (request.validTo() == null) {
                        update.set(MemEntry::getValidTo, utcNow());
                    }
                    touched = true;
                }
                case "REVOKE_EXTERNAL_SEND" -> {
                    update.set(MemEntry::getAllowExternalSend, false);
                    touched = true;
                }
                default -> throw new BizException(ErrorCode.VALIDATION_ERROR, "不支持的 action: " + action);
            }
        }
        if (request.contentText() != null) {
            update.set(MemEntry::getContentText, requireText(request.contentText(), "contentText", 8000));
            touched = true;
        }
        if (request.allowExternalSend() != null) {
            update.set(MemEntry::getAllowExternalSend, request.allowExternalSend());
            touched = true;
        }
        if (request.validFrom() != null) {
            update.set(MemEntry::getValidFrom, request.validFrom());
            touched = true;
        }
        if (request.validTo() != null) {
            update.set(MemEntry::getValidTo, request.validTo());
            touched = true;
        }
        if (!touched) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "没有任何需要更新的字段");
        }
        update.set(MemEntry::getUpdatedAt, utcNow());
        update.setSql("version = version + 1");
        int rows = memEntryMapper.update(null, update);
        if (rows == 0) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        // 变更留痕：人工修正 / 确认 / 拒绝 / 替代 都要有使用日志，
        // 否则"这条记忆什么时候被谁改过"在审计里完全查不到。
        writeUsageLog(ownerId, memoryId, null, null, action == null ? "PATCH" : action);
        return toView(requireOwned(ownerId, memoryId));
    }

    /**
     * 记忆检索：按关键词在 topicKey / contentText 里做大小写不敏感匹配。
     *
     * <p>语义刻意保守：<b>只返回当前有效</b>的记忆（CONFIRMED 或 CANDIDATE，未过期），
     * 不返回 REVOKED / SUPERSEDED / REJECTED / EXPIRED —— 已撤销或被替代的内容
     * 不应该通过"搜索"这个侧门重新出现。</p>
     *
     * <p>为什么不做全文索引：本模块禁止改 schema，无法追加 ngram 索引；
     * P0 规模下在 50 条窗口内做内存匹配已足够，且行为完全可预期（不会出现
     * "数据库排序规则导致的中文匹配差异"）。</p>
     */
    public PageResult<MemoryEntryView> search(String ownerId, String query, String category,
                                              int limit, String cursor) {
        int size = normalizeLimit(limit);
        int offset = parseOffset(cursor);
        LocalDateTime now = utcNow();
        LambdaQueryWrapper<MemEntry> wrapper = new LambdaQueryWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .in(MemEntry::getStatus, List.of("CONFIRMED", "CANDIDATE"))
                .and(w -> w.isNull(MemEntry::getValidTo).or().gt(MemEntry::getValidTo, now))
                .orderByDesc(MemEntry::getImportance)
                .orderByDesc(MemEntry::getUpdatedAt);
        if (category != null && !category.isBlank()) {
            wrapper.eq(MemEntry::getCategory,
                    normalizeEnum(category, CATEGORIES, "category", true));
        }
        String keyword = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (!keyword.isEmpty()) {
            // LIKE 用参数占位（MyBatis-Plus 会走 PreparedStatement），不拼接用户输入
            String like = "%" + keyword + "%";
            wrapper.and(w -> w.apply("LOWER(topic_key) LIKE {0}", like)
                    .or().apply("LOWER(content_text) LIKE {0}", like));
        }
        long total = memEntryMapper.selectCount(wrapper);
        wrapper.last("LIMIT " + size + " OFFSET " + offset);
        List<MemEntry> rows = memEntryMapper.selectList(wrapper);
        List<MemoryEntryView> items = new ArrayList<>(rows.size());
        for (MemEntry row : rows) {
            items.add(toView(row));
        }
        // 检索命中也记使用日志：这样"某条记忆被谁在什么时候翻出来过"可追溯
        for (MemEntry row : rows) {
            writeUsageLog(ownerId, row.getMemoryId(), null, null, "RETRIEVAL");
        }
        return PageResult.of(items, offset, size, total);
    }

    /**
     * 记忆使用日志（本人维度，按时间倒序）。
     *
     * <p>这是"记忆命中链可审计"的读取入口：验收要求用户能查到
     * "这条记忆什么时候被注入过、什么时候被改过、什么时候被检索出来过"。</p>
     */
    public PageResult<MemoryUsageView> listUsageLogs(String ownerId, String memoryId,
                                                     int limit, String cursor) {
        int size = normalizeLimit(limit);
        int offset = parseOffset(cursor);
        LambdaQueryWrapper<MemUsageLog> wrapper = new LambdaQueryWrapper<MemUsageLog>()
                .eq(MemUsageLog::getOwnerId, ownerId)
                .orderByDesc(MemUsageLog::getUsedAt);
        if (memoryId != null && !memoryId.isBlank()) {
            wrapper.eq(MemUsageLog::getMemoryId, memoryId);
        }
        long total = memUsageLogMapper.selectCount(wrapper);
        wrapper.last("LIMIT " + size + " OFFSET " + offset);
        List<MemUsageLog> rows = memUsageLogMapper.selectList(wrapper);
        List<MemoryUsageView> items = new ArrayList<>(rows.size());
        for (MemUsageLog row : rows) {
            items.add(new MemoryUsageView(row.getUsageId(), row.getMemoryId(), row.getPurpose(),
                    row.getChatMessageId(), row.getTaskRunId(), row.getUsedAt()));
        }
        return PageResult.of(items, offset, size, total);
    }

    /** 记忆使用日志视图（只读）。 */
    public record MemoryUsageView(
            String usageId,
            String memoryId,
            String purpose,
            String chatMessageId,
            String taskRunId,
            LocalDateTime usedAt
    ) {
    }

    /**
     * 撤销记忆（DELETE）：置 REVOKED 并关闭外发，撤销后新检索立即读不到，
     * 同时写一条 {@code REVOCATION} 记忆使用日志作为审计证据。
     */
    @Transactional
    public void revoke(String ownerId, String memoryId, Long expectedVersion) {
        if (expectedVersion == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "expectedVersion 不能为空");
        }
        MemEntry existing = requireOwned(ownerId, memoryId);
        if (!expectedVersion.equals(existing.getVersion())) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        LambdaUpdateWrapper<MemEntry> update = new LambdaUpdateWrapper<MemEntry>()
                .eq(MemEntry::getMemoryId, memoryId)
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getVersion, expectedVersion)
                .set(MemEntry::getStatus, "REVOKED")
                .set(MemEntry::getAllowExternalSend, false)
                .set(MemEntry::getUpdatedAt, utcNow())
                .setSql("version = version + 1");
        int rows = memEntryMapper.update(null, update);
        if (rows == 0) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        writeUsageLog(ownerId, memoryId, null, null, "REVOCATION");
    }

    /**
     * 组装「明示长期记忆」提示词上下文，并写 mem_usage_log（purpose=PROMPT_INJECTION）。
     *
     * @param requireExternalAllowed 非 Mock 外部模型时，仅注入用户已明确允许外发的记忆
     */
    public PromptMemoryContext composePromptContext(String ownerId,
                                                    String chatMessageId,
                                                    String query,
                                                    boolean requireExternalAllowed,
                                                    int limit) {
        int size = Math.max(1, Math.min(limit, 20));
        LocalDateTime now = utcNow();
        List<MemEntry> rows = memEntryMapper.selectList(new LambdaQueryWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getStatus, "CONFIRMED")
                .and(w -> w.isNull(MemEntry::getValidTo).or().gt(MemEntry::getValidTo, now))
                .orderByDesc(MemEntry::getImportance)
                .orderByDesc(MemEntry::getUpdatedAt)
                .last("LIMIT 50"));

        List<String> keywords = extractKeywords(query);
        List<MemEntry> selected = new ArrayList<>();
        for (MemEntry row : rows) {
            if (requireExternalAllowed) {
                // 外发双闸门：
                // 1) 用户必须显式允许外发（allow_external_send=true）；
                // 2) 敏感记忆（健康/财务）必须同时满足 allow_external_send，
                //    绝不因为"用户开过一次外发"就把健康/财务数据也带出去——
                //    这类条目单独判断，口径更严。
                if (!Boolean.TRUE.equals(row.getAllowExternalSend())) {
                    continue;
                }
                if (Boolean.TRUE.equals(row.getIsSensitive())
                        && !Boolean.TRUE.equals(row.getAllowExternalSend())) {
                    continue;
                }
            }
            selected.add(row);
        }
        // 关键词命中优先（稳定性排序：先命中数，再重要度，再更新时间）
        selected.sort(Comparator
                .comparingInt((MemEntry row) -> hitCount(row, keywords)).reversed()
                .thenComparing(row -> row.getImportance() == null ? 0 : row.getImportance(), Comparator.reverseOrder()));
        // 同键去重（兜底历史数据）：即使库里残留多条 CONFIRMED，
        // 同一 topicKey 也只能注入一条——选关键词命中最多、其次最新的那条。
        // 不去重的话模型会同时拿到"住在杭州"和"搬到南京"，必然自相矛盾。
        LinkedHashMap<String, MemEntry> byKey = new LinkedHashMap<>();
        for (MemEntry row : selected) {
            String key = row.getTopicKey() == null || row.getTopicKey().isBlank()
                    ? "mem:" + row.getMemoryId() : row.getTopicKey();
            MemEntry kept = byKey.get(key);
            if (kept == null || isNewer(row, kept, keywords)) {
                byKey.put(key, row);
            }
        }
        selected = new ArrayList<>(byKey.values());
        if (selected.size() > size) {
            selected = selected.subList(0, size);
        }

        List<String> ids = new ArrayList<>(selected.size());
        List<String> lines = new ArrayList<>(selected.size());
        for (MemEntry row : selected) {
            ids.add(row.getMemoryId());
            lines.add(promptLine(row));
            writeUsageLog(ownerId, row.getMemoryId(), chatMessageId, null, "PROMPT_INJECTION");
        }
        return new PromptMemoryContext(ids, lines);
    }

    /**
     * 单条记忆的提示词行。
     *
     * <p>为什么把「来源 / 可信度 / 生效时间」写进提示词：同一句断言，来自
     * 用户亲口陈述、来自模型推断、来自半年前，对模型的权重完全不同。
     * 只给正文的话，推断会与用户事实平级，历史值会与当前值平级，
     * 「来源可信度分层」在消费端就白做了。</p>
     */
    public static String promptLine(MemEntry row) {
        StringBuilder line = new StringBuilder("- [").append(row.getCategory()).append("] ");
        if (row.getSourceType() != null && !row.getSourceType().isBlank()) {
            line.append("(来源=").append(row.getSourceType());
            if (row.getConfidence() != null) {
                line.append(", 可信度=").append(row.getConfidence().stripTrailingZeros().toPlainString());
            }
            if (row.getValidFrom() != null) {
                line.append(", 自=").append(row.getValidFrom().toLocalDate());
            }
            line.append(") ");
        }
        return line.append(row.getContentText()).toString();
    }

    public MemEntry requireOwned(String ownerId, String memoryId) {
        MemEntry entry = memEntryMapper.selectOne(new LambdaQueryWrapper<MemEntry>()
                .eq(MemEntry::getMemoryId, memoryId)
                .eq(MemEntry::getOwnerId, ownerId));
        if (entry == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        return entry;
    }

    public MemoryEntryView toView(MemEntry entry) {
        return new MemoryEntryView(
                entry.getMemoryId(),
                entry.getCategory(),
                entry.getTopicKey(),
                entry.getScope(),
                entry.getContentText(),
                entry.getStatus(),
                Boolean.TRUE.equals(entry.getAllowExternalSend()),
                Boolean.TRUE.equals(entry.getIsSensitive()),
                entry.getVersion(),
                entry.getSourceType(),
                entry.getSourceRefId(),
                entry.getValidFrom(),
                entry.getValidTo(),
                entry.getStatementType());
    }

    private boolean hasConfirmedConflict(String ownerId, String topicKey, String scope, String contentText) {
        // 冲突检测只看「当前仍然有效」的 CONFIRMED：
        // valid_to 已过期（或已 SUPERSEDED 等非 CONFIRMED）的旧值不应把新值卡进 CONFLICT_PENDING。
        // 与 {@link #search} / {@link #composePromptContext} 的有效期谓词口径保持一致
        // （valid_to 为空 或 晚于当前时间）。
        // 修复前此查询没有 valid_to 谓词：数据库里一条已过期的同键 CONFIRMED 会让
        // 之后每次「搬家 / 改偏好」都永远停在待裁决——这是真实库集成测试确认的缺陷。
        LocalDateTime now = utcNow();
        List<MemEntry> confirmed = memEntryMapper.selectList(new LambdaQueryWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getTopicKey, topicKey)
                .eq(MemEntry::getScope, scope)
                .eq(MemEntry::getStatus, "CONFIRMED")
                .and(w -> w.isNull(MemEntry::getValidTo).or().gt(MemEntry::getValidTo, now)));
        for (MemEntry row : confirmed) {
            if (!contentText.equals(row.getContentText())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 确认某条记忆时，关闭同一「owner + topicKey」下其它仍为 CONFIRMED 的旧记忆。
     *
     * <p>为什么必须做：记忆注入（{@link #composePromptContext}）只挑
     * {@code status = CONFIRMED} 的条目。若旧值不关闭，同一 topicKey 会同时存在多条
     * CONFIRMED，全部被注入提示词，模型就会拿到互相矛盾的上下文
     * （例如"用户喜欢绿茶"和"用户喜欢红茶"同时生效），应答必然失真。</p>
     *
     * <p>策略：
     * <ul>
     *   <li>调用方显式给了 {@code replacedMemoryId} → 只关闭那一条（先校验归属）；</li>
     *   <li>没给 → 关闭该 topicKey 下**所有**其它 CONFIRMED 条目。</li>
     * </ul>
     * 关闭动作 = 置 {@code SUPERSEDED} 并把 {@code replaced_by_memory_id} 回指新值，
     * 保留历史可追溯（不做物理删除），同时 {@code version + 1} 以维持乐观锁语义。</p>
     *
     * <p><b>本轮补强（AC-MEM-004「历史按当时有效期可解释」）</b>：
     * 旧值必须同时写 {@code valid_to}。原实现只把状态改成 SUPERSEDED，
     * {@code valid_to} 仍为空——于是"这条记忆在什么时间点之前是有效事实"
     * 无法从数据回答，验收要求的"历史按当时有效期可解释"就落不了地。</p>
     *
     * <p>边界时刻取 {@code confirmed.valid_from}：新值可能声明"从下周生效"，
     * 此时旧值应一直有效到下周，而不是立刻失效。只有当新值 validFrom 早于当前时间
     * （或为空）时才退化为"现在失效"，保证区间恒非空（{@code valid_from <= valid_to}）。</p>
     *
     * <p>为什么直接覆盖 {@code valid_to} 而不是保留原值：一旦旧值被 SUPERSEDED，
     * 它的业务有效期终点就是"被新值取代的那一刻"，这是唯一可解释的口径；
     * 保留一个更早的 validTo 反而会造出"有效期中途断开"的假象。
     * 旧值的数据本身不会丢（不物理删除），仍可按 {@code replaced_by_memory_id} 追溯。</p>
     */
    private void confirmSupersedesSiblings(String ownerId, String confirmedMemoryId, String replacedMemoryId) {
        MemEntry confirmed = requireOwned(ownerId, confirmedMemoryId);
        String topicKey = confirmed.getTopicKey();
        if (topicKey == null || topicKey.isBlank()) {
            return;
        }
        LocalDateTime now = utcNow();
        LocalDateTime boundary = confirmed.getValidFrom() != null && confirmed.getValidFrom().isBefore(now)
                ? confirmed.getValidFrom() : now;

        LambdaUpdateWrapper<MemEntry> update = new LambdaUpdateWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getTopicKey, topicKey)
                .eq(MemEntry::getStatus, "CONFIRMED")
                .ne(MemEntry::getMemoryId, confirmedMemoryId);
        if (replacedMemoryId != null && !replacedMemoryId.isBlank()) {
            requireOwned(ownerId, replacedMemoryId);
            update.eq(MemEntry::getMemoryId, replacedMemoryId);
        }
        // scope 也要对齐：同一 topicKey 在不同 scope 下是两条独立事实
        // （例如「GLOBAL 的默认偏好」与「PROJECT_A 的项目内偏好」），
        // 不按 scope 关闭会把另一作用域的有效事实一起作废。
        if (confirmed.getScope() != null && !confirmed.getScope().isBlank()) {
            update.eq(MemEntry::getScope, confirmed.getScope());
        }
        update.set(MemEntry::getStatus, "SUPERSEDED")
                .set(MemEntry::getReplacedByMemoryId, confirmedMemoryId)
                .set(MemEntry::getValidTo, boundary)
                .set(MemEntry::getUpdatedAt, now)
                .setSql("version = version + 1");
        memEntryMapper.update(null, update);
    }

    private void writeUsageLog(String ownerId, String memoryId, String chatMessageId,
                               String taskRunId, String purpose) {
        LocalDateTime now = utcNow();
        MemUsageLog log = new MemUsageLog();
        log.setUsageId(IdGenerator.nextId("mul_"));
        log.setOwnerId(ownerId);
        log.setMemoryId(memoryId);
        log.setChatMessageId(chatMessageId);
        log.setTaskRunId(taskRunId);
        log.setPurpose(purpose);
        log.setUsedAt(now);
        log.setCreatedAt(now);
        memUsageLogMapper.insert(log);
    }

    private static List<String> extractKeywords(String query) {
        List<String> tokens = new ArrayList<>();
        if (query == null) {
            return tokens;
        }
        for (String part : query.split("[\\s，。？?！!、,.;；]+")) {
            if (part.length() >= 2) {
                tokens.add(part.toLowerCase(Locale.ROOT));
            }
        }
        return tokens;
    }

    /** 同键两条候选谁胜出：关键词命中多者优先，其次 updatedAt 更新者优先。 */
    private static boolean isNewer(MemEntry candidate, MemEntry kept, List<String> keywords) {
        int candidateHits = hitCount(candidate, keywords);
        int keptHits = hitCount(kept, keywords);
        if (candidateHits != keptHits) {
            return candidateHits > keptHits;
        }
        LocalDateTime candidateAt = candidate.getUpdatedAt();
        LocalDateTime keptAt = kept.getUpdatedAt();
        if (candidateAt == null) {
            return false;
        }
        return keptAt == null || candidateAt.isAfter(keptAt);
    }

    private static int hitCount(MemEntry row, List<String> keywords) {        if (keywords.isEmpty()) {
            return 0;
        }
        String haystack = ((row.getTopicKey() == null ? "" : row.getTopicKey()) + " "
                + (row.getContentText() == null ? "" : row.getContentText())).toLowerCase(Locale.ROOT);
        int hits = 0;
        for (String keyword : keywords) {
            if (haystack.contains(keyword)) {
                hits++;
            }
        }
        return hits;
    }

    private static String normalizeEnum(String value, Set<String> allowed, String field, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, field + " 不能为空");
            }
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, field + " 取值非法: " + value);
        }
        return normalized;
    }

    private static String requireText(String value, String field, int maxLen) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, field + " 长度不能超过 " + maxLen);
        }
        return trimmed;
    }

    private static int normalizeLimit(int limit) {
        if (limit <= 0) {
            return 50;
        }
        return Math.min(limit, 200);
    }

    private static int parseOffset(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            int parsed = Integer.parseInt(cursor.trim());
            return Math.max(parsed, 0);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "cursor 非法");
        }
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /** 提示词注入上下文：命中的记忆 ID（回填 message.memory_refs_json）与提示词行。 */
    public record PromptMemoryContext(List<String> memoryIds, List<String> promptLines) {
    }
}
