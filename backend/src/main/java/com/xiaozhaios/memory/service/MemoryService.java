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
        entry.setAllowExternalSend(Boolean.TRUE.equals(request.allowExternalSend()));
        entry.setConfidence(confirmed ? new BigDecimal("0.900") : new BigDecimal("0.400"));
        entry.setImportance(3);
        entry.setValidFrom(request.validFrom() != null ? request.validFrom() : now);
        entry.setValidTo(request.validTo());
        entry.setSourceType(sourceType);
        entry.setSourceRefId(request.sourceRefId());
        entry.setVersion(1L);
        entry.setCreatedAt(now);
        entry.setUpdatedAt(now);
        memEntryMapper.insert(entry);
        return toView(entry);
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
                    touched = true;
                }
                case "SUPERSEDE" -> {
                    if (request.replacedMemoryId() == null || request.replacedMemoryId().isBlank()) {
                        throw new BizException(ErrorCode.VALIDATION_ERROR, "SUPERSEDE 需要提供 replacedMemoryId");
                    }
                    requireOwned(ownerId, request.replacedMemoryId());
                    update.set(MemEntry::getStatus, "SUPERSEDED");
                    update.set(MemEntry::getReplacedByMemoryId, request.replacedMemoryId());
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
        return toView(requireOwned(ownerId, memoryId));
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
            if (requireExternalAllowed && !Boolean.TRUE.equals(row.getAllowExternalSend())) {
                continue;
            }
            selected.add(row);
        }
        // 关键词命中优先（稳定性排序：先命中数，再重要度，再更新时间）
        selected.sort(Comparator
                .comparingInt((MemEntry row) -> hitCount(row, keywords)).reversed()
                .thenComparing(row -> row.getImportance() == null ? 0 : row.getImportance(), Comparator.reverseOrder()));
        if (selected.size() > size) {
            selected = selected.subList(0, size);
        }

        List<String> ids = new ArrayList<>(selected.size());
        List<String> lines = new ArrayList<>(selected.size());
        for (MemEntry row : selected) {
            ids.add(row.getMemoryId());
            lines.add("- [" + row.getCategory() + "] " + row.getContentText());
            writeUsageLog(ownerId, row.getMemoryId(), chatMessageId, null, "PROMPT_INJECTION");
        }
        return new PromptMemoryContext(ids, lines);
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
        List<MemEntry> confirmed = memEntryMapper.selectList(new LambdaQueryWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getTopicKey, topicKey)
                .eq(MemEntry::getScope, scope)
                .eq(MemEntry::getStatus, "CONFIRMED"));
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
     * <p>为什么必须做：记忆注入（{@link #buildPromptContext}）只挑
     * {@code status = CONFIRMED} 的条目。若旧值不关闭，同一 topicKey 会同时存在多条
     * CONFIRMED，全部被注入提示词，模型就会拿到互相矛盾的上下文
     * （例如"用户喜欢绿茶"和"用户喜欢红茶"同时生效），应答必然失真。
     *
     * <p>策略：
     * <ul>
     *   <li>调用方显式给了 {@code replacedMemoryId} → 只关闭那一条（先校验归属）；</li>
     *   <li>没给 → 关闭该 topicKey 下**所有**其它 CONFIRMED 条目。</li>
     * </ul>
     * 关闭动作 = 置 {@code SUPERSEDED} 并把 {@code replaced_by_memory_id} 回指新值，
     * 保留历史可追溯（不做物理删除），同时 {@code version + 1} 以维持乐观锁语义。
     */
    private void confirmSupersedesSiblings(String ownerId, String confirmedMemoryId, String replacedMemoryId) {
        MemEntry confirmed = requireOwned(ownerId, confirmedMemoryId);
        String topicKey = confirmed.getTopicKey();
        if (topicKey == null || topicKey.isBlank()) {
            return;
        }
        LambdaUpdateWrapper<MemEntry> update = new LambdaUpdateWrapper<MemEntry>()
                .eq(MemEntry::getOwnerId, ownerId)
                .eq(MemEntry::getTopicKey, topicKey)
                .eq(MemEntry::getStatus, "CONFIRMED")
                .ne(MemEntry::getMemoryId, confirmedMemoryId);
        if (replacedMemoryId != null && !replacedMemoryId.isBlank()) {
            requireOwned(ownerId, replacedMemoryId);
            update.eq(MemEntry::getMemoryId, replacedMemoryId);
        }
        update.set(MemEntry::getStatus, "SUPERSEDED")
                .set(MemEntry::getReplacedByMemoryId, confirmedMemoryId)
                .set(MemEntry::getUpdatedAt, utcNow())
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

    private static int hitCount(MemEntry row, List<String> keywords) {
        if (keywords.isEmpty()) {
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
