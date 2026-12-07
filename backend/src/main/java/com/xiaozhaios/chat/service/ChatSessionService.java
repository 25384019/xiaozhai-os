package com.xiaozhaios.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.chat.dto.ChatSessionCreateRequest;
import com.xiaozhaios.chat.dto.ChatSessionPatchRequest;
import com.xiaozhaios.chat.dto.ChatSessionView;
import com.xiaozhaios.chat.dto.PageResult;
import com.xiaozhaios.chat.entity.ChatMessage;
import com.xiaozhaios.chat.entity.ChatSession;
import com.xiaozhaios.chat.mapper.ChatMessageMapper;
import com.xiaozhaios.chat.mapper.ChatSessionMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.service.ProviderService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 对话会话服务：创建 / 列表 / 编辑（标题、模式、绑定知识库、当前供应商与模型）。
 */
@Service
public class ChatSessionService {

    private static final List<String> MODES = List.of("QA", "AGENT");

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ProviderService providerService;

    public ChatSessionService(ChatSessionMapper sessionMapper,
                              ChatMessageMapper messageMapper,
                              ProviderService providerService) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.providerService = providerService;
    }

    public PageResult<ChatSessionView> list(String ownerId, int limit, String cursor) {
        int size = normalizeLimit(limit);
        int offset = parseOffset(cursor);
        LambdaQueryWrapper<ChatSession> wrapper = new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getOwnerId, ownerId)
                .orderByDesc(ChatSession::getUpdatedAt);
        long total = sessionMapper.selectCount(wrapper);
        wrapper.last("LIMIT " + size + " OFFSET " + offset);
        List<ChatSession> rows = sessionMapper.selectList(wrapper);
        List<ChatSessionView> items = new ArrayList<>(rows.size());
        for (ChatSession row : rows) {
            items.add(toView(row));
        }
        return PageResult.of(items, offset, size, total);
    }

    public ChatSessionView create(String ownerId, ChatSessionCreateRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String title = requireText(request.title(), "title", 255);
        String mode = normalizeMode(request.mode(), "QA");
        if (request.providerId() != null && !request.providerId().isBlank()) {
            providerService.requireOwned(ownerId, request.providerId());
        }
        LocalDateTime now = utcNow();
        ChatSession session = new ChatSession();
        session.setSessionId(IdGenerator.nextId("chs_"));
        session.setOwnerId(ownerId);
        session.setTitle(title);
        session.setMode(mode);
        session.setActiveProviderId(blankToNull(request.providerId()));
        session.setActiveModel(blankToNull(request.model()));
        session.setBoundKbIds(request.kbIds() == null ? List.of() : new ArrayList<>(request.kbIds()));
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        sessionMapper.insert(session);
        return toView(session);
    }

    public ChatSessionView patch(String ownerId, String sessionId, ChatSessionPatchRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        ChatSession session = requireOwned(ownerId, sessionId);
        boolean touched = false;
        if (request.title() != null) {
            session.setTitle(requireText(request.title(), "title", 255));
            touched = true;
        }
        if (request.mode() != null) {
            session.setMode(normalizeMode(request.mode(), session.getMode()));
            touched = true;
        }
        if (request.providerId() != null) {
            if (request.providerId().isBlank()) {
                session.setActiveProviderId(null);
            } else {
                providerService.requireOwned(ownerId, request.providerId());
                session.setActiveProviderId(request.providerId());
            }
            touched = true;
        }
        if (request.model() != null) {
            session.setActiveModel(blankToNull(request.model()));
            touched = true;
        }
        List<String> kbIds = request.effectiveKbIds();
        if (kbIds != null) {
            session.setBoundKbIds(new ArrayList<>(kbIds));
            touched = true;
        }
        if (!touched) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "没有任何需要更新的字段");
        }
        session.setUpdatedAt(utcNow());
        sessionMapper.updateById(session);
        return toView(session);
    }

    public ChatSession requireOwned(String ownerId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw BizException.notFoundOrUnauthorized();
        }
        ChatSession session = sessionMapper.selectOne(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getSessionId, sessionId)
                .eq(ChatSession::getOwnerId, ownerId));
        if (session == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        return session;
    }

    /**
     * 删除会话前的影响预览：列出该会话关联到的长期记忆（memoryRefs）。
     *
     * <p>AC-MEM-001 验收原文要求「<b>删除会话前提示独立记忆关系</b>」。
     * 之前系统没有删除会话接口（DELETE 返回 405），这条子句无从实现。
     * 这里先提供「删除前能看到哪些记忆与本会话相关」，再由前端弹确认框，
     * 最后才真正删除（见 {@link #delete}）。</p>
     */
    public Map<String, Object> deletionImpact(String ownerId, String sessionId) {
        requireOwned(ownerId, sessionId);
        List<ChatMessage> messages = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getOwnerId, ownerId)
                .orderByAsc(ChatMessage::getCreatedAt));
        // 汇总消息里出现过的 memoryRefs（同一会话可能多条消息引用同一记忆，去重）
        java.util.LinkedHashSet<String> memoryIds = new java.util.LinkedHashSet<>();
        for (ChatMessage message : messages) {
            List<String> refs = message.getMemoryRefs();
            if (refs != null) {
                for (String ref : refs) {
                    if (ref != null && !ref.isBlank()) {
                        memoryIds.add(ref);
                    }
                }
            }
        }
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("sessionId", sessionId);
        body.put("messageCount", messages.size());
        body.put("referencedMemoryIds", new java.util.ArrayList<>(memoryIds));
        // 明确告知：删除会话不会删除长期记忆本身（记忆是用户级资产，独立于会话）
        body.put("memoryEntriesPreserved", true);
        body.put("notice", memoryIds.isEmpty()
                ? "本会话未关联长期记忆，删除后不可恢复。"
                : "本会话关联 " + memoryIds.size() + " 条长期记忆；删除会话不会删除这些记忆，它们仍可在「长期记忆」页查看。");
        return body;
    }

    /**
     * 删除会话（连同其消息）。会话本身无软删除字段，按「物理删除 + 先校验归属」处理。
     *
     * <p>安全：先 {@code requireOwned} 做归属校验（越权统一 404 隐身），再删消息、删会话。
     * 长期记忆（{@code mem_entry}）**不删**——它属于用户级资产，会话只是引用它。</p>
     */
    @Transactional
    public void delete(String ownerId, String sessionId) {
        requireOwned(ownerId, sessionId);
        messageMapper.delete(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getOwnerId, ownerId));
        sessionMapper.delete(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getSessionId, sessionId)
                .eq(ChatSession::getOwnerId, ownerId));
    }

    public ChatSessionView toView(ChatSession session) {
        return new ChatSessionView(
                session.getSessionId(),
                session.getTitle(),
                session.getMode(),
                session.getActiveProviderId(),
                session.getActiveModel(),
                session.getBoundKbIds() == null ? List.of() : session.getBoundKbIds(),
                session.getCreatedAt(),
                session.getUpdatedAt());
    }

    private static String normalizeMode(String mode, String fallback) {
        String value = mode == null || mode.isBlank() ? fallback : mode.trim().toUpperCase(Locale.ROOT);
        if (!MODES.contains(value)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "mode 仅支持 QA 或 AGENT");
        }
        return value;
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

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static int normalizeLimit(int limit) {
        return limit <= 0 ? 50 : Math.min(limit, 200);
    }

    private static int parseOffset(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            return Math.max(Integer.parseInt(cursor.trim()), 0);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "cursor 非法");
        }
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
