package com.xiaozhaios.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.chat.dto.ChatMessageView;
import com.xiaozhaios.chat.dto.ChatSendRequest;
import com.xiaozhaios.chat.dto.ChatSendResponse;
import com.xiaozhaios.chat.dto.CitationView;
import com.xiaozhaios.chat.dto.PageResult;
import com.xiaozhaios.chat.entity.ChatMessage;
import com.xiaozhaios.chat.entity.ChatSession;
import com.xiaozhaios.chat.mapper.ChatMessageMapper;
import com.xiaozhaios.chat.mapper.ChatSessionMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.KbPort;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.memory.service.MemoryService;
import com.xiaozhaios.provider.service.ProviderService;
import com.xiaozhaios.provider.spi.AiModelClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 对话核心服务：提交消息 →（QA 模式先经 {@link KbPort} 检索引用）→ 异步流式生成 → SSE 订阅。
 *
 * <p>本服务只依赖 {@code kernel.port.in.KbPort} 接口与 provider 模块，不 import 任何 kb/agent 内部类。
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private static final Set<String> MODES = Set.of("QA", "AGENT");
    private static final Set<String> TERMINAL_STATUSES =
            Set.of("COMPLETED", "CANCELLED", "INTERRUPTED", "FAILED");
    private static final String STREAM_URL_PREFIX = "/api/v1/chat/streams/";

    private final ChatSessionService sessionService;
    private final ChatGenerationService generationService;
    private final ProviderService providerService;
    private final MemoryService memoryService;
    private final ChatMessageMapper messageMapper;
    private final ChatSessionMapper sessionMapper;
    private final ObjectProvider<KbPort> kbPortProvider;

    public ChatService(ChatSessionService sessionService,
                       ChatGenerationService generationService,
                       ProviderService providerService,
                       MemoryService memoryService,
                       ChatMessageMapper messageMapper,
                       ChatSessionMapper sessionMapper,
                       ObjectProvider<KbPort> kbPortProvider) {
        this.sessionService = sessionService;
        this.generationService = generationService;
        this.providerService = providerService;
        this.memoryService = memoryService;
        this.messageMapper = messageMapper;
        this.sessionMapper = sessionMapper;
        this.kbPortProvider = kbPortProvider;
    }

    /**
     * 提交用户消息并异步启动流式回答，立即返回 202 受理结果。
     */
    public ChatSendResponse sendMessage(String ownerId, String sessionId, ChatSendRequest request) {
        if (request == null || request.content() == null || request.content().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "content 不能为空");
        }
        String content = request.content().trim();
        if (content.length() > 8000) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "content 长度不能超过 8000");
        }
        ChatSession session = sessionService.requireOwned(ownerId, sessionId);
        String mode = request.mode() == null || request.mode().isBlank()
                ? session.getMode() : request.mode().trim().toUpperCase(Locale.ROOT);
        if (!MODES.contains(mode)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "mode 仅支持 QA 或 AGENT");
        }

        // 1) 选择供应商（缺省用会话当前供应商，再缺省用默认 Mock）
        String requestedProviderId = firstNonBlank(request.providerId(), session.getActiveProviderId());
        ProviderService.ResolvedProvider resolved = providerService.resolve(ownerId, requestedProviderId);
        String model = firstNonBlank(request.model(),
                firstNonBlank(session.getActiveModel(), resolved.endpoint().defaultModel()));

        // 2) QA 模式：先检索知识库引用（失败不阻断回答，只降级为无引用）
        List<String> kbIds = request.kbIds() != null ? request.kbIds() : session.getBoundKbIds();
        List<CitationView> citations = "QA".equals(mode) ? retrieveCitations(ownerId, kbIds, content) : List.of();

        // 3) 长期记忆：仅注入 CONFIRMED 且未过期；外部模型还要求 allowExternalSend
        String assistantMessageId = IdGenerator.nextId("msg_");
        MemoryService.PromptMemoryContext memoryContext = memoryService.composePromptContext(
                ownerId, assistantMessageId, content, !resolved.mock(), 5);

        // 4) 构造多轮上下文（最近 10 条已完成消息）
        List<AiModelClient.ChatMessageItem> chatMessages = new ArrayList<>();
        String systemPrompt = buildSystemPrompt(mode, citations, memoryContext.promptLines());
        chatMessages.add(new AiModelClient.ChatMessageItem("system", systemPrompt));
        chatMessages.addAll(loadHistory(ownerId, sessionId));
        chatMessages.add(new AiModelClient.ChatMessageItem("user", content));

        LocalDateTime now = utcNow();

        // 5) 落用户消息
        ChatMessage userMessage = new ChatMessage();
        userMessage.setMessageId(IdGenerator.nextId("msg_"));
        userMessage.setOwnerId(ownerId);
        userMessage.setSessionId(sessionId);
        userMessage.setRole("USER");
        userMessage.setContentText(content);
        userMessage.setStatus("COMPLETED");
        userMessage.setLastSeq(0L);
        userMessage.setCreatedAt(now);
        userMessage.setUpdatedAt(now);
        messageMapper.insert(userMessage);

        // 6) 落助手占位消息（STREAMING），引用与记忆命中同时入库
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("providerId", resolved.config().getProviderId());
        snapshot.put("providerName", resolved.config().getName());
        snapshot.put("model", model);
        snapshot.put("mode", mode);
        snapshot.put("mock", resolved.mock());

        ChatMessage assistant = new ChatMessage();
        // 助手消息时间戳比用户消息晚 2ms，保证按 created_at 正序读取时「先问后答」顺序稳定
        LocalDateTime assistantCreatedAt = now.plusNanos(2_000_000L);
        assistant.setMessageId(assistantMessageId);
        assistant.setOwnerId(ownerId);
        assistant.setSessionId(sessionId);
        assistant.setParentMessageId(userMessage.getMessageId());
        assistant.setRole("ASSISTANT");
        assistant.setContentText("");
        assistant.setStatus("STREAMING");
        assistant.setModelSnapshot(snapshot);
        assistant.setCitations(citations.isEmpty() ? null : citations);
        assistant.setMemoryRefs(memoryContext.memoryIds().isEmpty() ? null : memoryContext.memoryIds());
        assistant.setLastSeq(0L);
        assistant.setCreatedAt(assistantCreatedAt);
        assistant.setUpdatedAt(assistantCreatedAt);
        messageMapper.insert(assistant);

        // 7) 回写会话当前供应商/模型，并在默认标题时用首问内容自动命名
        ChatSession sessionUpdate = new ChatSession();
        sessionUpdate.setSessionId(sessionId);
        sessionUpdate.setActiveProviderId(resolved.config().getProviderId());
        sessionUpdate.setActiveModel(model);
        if (isDefaultTitle(session.getTitle())) {
            sessionUpdate.setTitle(truncate(content, 30));
        }
        sessionUpdate.setUpdatedAt(now);
        sessionMapper.updateById(sessionUpdate);

        // 8) 异步流式生成
        AiModelClient.ChatRequest chatRequest =
                new AiModelClient.ChatRequest(model, chatMessages, List.of(), true);
        try {
            generationService.start(new ChatGenerationService.GenerationTask(
                    ownerId,
                    assistantMessageId,
                    resolved.config().getProviderId(),
                    model,
                    resolved.client(),
                    resolved.endpoint(),
                    chatRequest,
                    citations));
        } catch (RuntimeException ex) {
            log.error("启动对话生成失败 [messageId={}]", assistantMessageId, ex);
            ChatMessage failed = new ChatMessage();
            failed.setMessageId(assistantMessageId);
            failed.setStatus("FAILED");
            failed.setUpdatedAt(utcNow());
            messageMapper.updateById(failed);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "对话生成任务启动失败，请重试");
        }

        // AGENT 模式的后台任务由 task/agent 模块承接，P0 此处仅返回流地址（taskRunId 暂为空）
        return new ChatSendResponse(assistantMessageId, null, STREAM_URL_PREFIX + assistantMessageId);
    }

    /** 单条消息快照（断流/游标过期时前端兜底拉取）。 */
    public ChatMessageView getMessage(String ownerId, String messageId) {
        return toView(requireOwned(ownerId, messageId));
    }

    /** 会话内消息快照（按创建时间正序，含 citations / memoryRefs / lastSeq）。 */
    public PageResult<ChatMessageView> listMessages(String ownerId, String sessionId,
                                                    int limit, String cursor) {
        sessionService.requireOwned(ownerId, sessionId);
        int size = limit <= 0 ? 100 : Math.min(limit, 500);
        int offset = parseOffset(cursor);
        LambdaQueryWrapper<ChatMessage> wrapper = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getOwnerId, ownerId);
        long total = messageMapper.selectCount(wrapper);
        wrapper.orderByAsc(ChatMessage::getCreatedAt).last("LIMIT " + size + " OFFSET " + offset);
        List<ChatMessage> rows = messageMapper.selectList(wrapper);
        List<ChatMessageView> items = new ArrayList<>(rows.size());
        for (ChatMessage row : rows) {
            items.add(toView(row));
        }
        return PageResult.of(items, offset, size, total);
    }

    /**
     * 取消生成：协作式中断生成线程，保留已生成部分文本并置 {@code CANCELLED}。
     * 若生成线程已不存在（如服务重启），则直接落终态。
     */
    public ChatMessageView cancel(String ownerId, String messageId) {
        ChatMessage message = requireOwned(ownerId, messageId);
        if (TERMINAL_STATUSES.contains(message.getStatus())) {
            return toView(message);
        }
        boolean signalled = generationService.requestCancel(messageId);
        if (!signalled) {
            ChatMessage update = new ChatMessage();
            update.setMessageId(messageId);
            update.setStatus("CANCELLED");
            update.setUpdatedAt(utcNow());
            messageMapper.updateById(update);
            return toView(requireOwned(ownerId, messageId));
        }
        // 等待生成线程感知取消信号并落终态（最多 1 秒），保证返回状态可靠
        for (int i = 0; i < 20; i++) {
            try {
                Thread.sleep(50L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            ChatMessage latest = requireOwned(ownerId, messageId);
            if (TERMINAL_STATUSES.contains(latest.getStatus())) {
                return toView(latest);
            }
        }
        return toView(requireOwned(ownerId, messageId));
    }

    private ChatMessage requireOwned(String ownerId, String messageId) {
        if (messageId == null || messageId.isBlank()) {
            throw BizException.notFoundOrUnauthorized();
        }
        ChatMessage message = messageMapper.selectOne(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getMessageId, messageId)
                .eq(ChatMessage::getOwnerId, ownerId));
        if (message == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        return message;
    }

    private List<CitationView> retrieveCitations(String ownerId, List<String> kbIds, String query) {
        if (kbIds == null || kbIds.isEmpty()) {
            return List.of();
        }
        KbPort kbPort = kbPortProvider.getIfAvailable();
        if (kbPort == null) {
            log.warn("KbPort 尚未提供实现，QA 模式本次不注入知识库引用");
            return List.of();
        }
        try {
            KbPort.KbSearchOutcome outcome = kbPort.searchChunks(ownerId, kbIds, query, 5);
            if (outcome == null || outcome.items() == null || outcome.items().isEmpty()) {
                return List.of();
            }
            List<CitationView> citations = new ArrayList<>(outcome.items().size());
            for (KbPort.KbCitationSnippet snippet : outcome.items()) {
                citations.add(new CitationView(
                        snippet.docId(),
                        snippet.revisionId(),
                        snippet.headingPath(),
                        snippet.charStart(),
                        snippet.charEnd(),
                        snippet.excerpt()));
            }
            return citations;
        } catch (RuntimeException ex) {
            log.warn("知识库检索失败，降级为无引用回答: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<AiModelClient.ChatMessageItem> loadHistory(String ownerId, String sessionId) {
        List<ChatMessage> history = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getOwnerId, ownerId)
                .in(ChatMessage::getRole, List.of("USER", "ASSISTANT"))
                .orderByDesc(ChatMessage::getCreatedAt)
                .last("LIMIT 10"));
        Collections.reverse(history);
        List<AiModelClient.ChatMessageItem> items = new ArrayList<>(history.size());
        for (ChatMessage message : history) {
            if (message.getContentText() == null || message.getContentText().isEmpty()) {
                continue;
            }
            String role = "USER".equals(message.getRole()) ? "user" : "assistant";
            items.add(new AiModelClient.ChatMessageItem(role, message.getContentText()));
        }
        return items;
    }

    private String buildSystemPrompt(String mode, List<CitationView> citations, List<String> memoryLines) {
        StringBuilder prompt = new StringBuilder(256);
        prompt.append("你是 XiaoZhaiOS 的个人知识助手，请用简体中文、条理清晰地回答。\n");
        if (!memoryLines.isEmpty()) {
            prompt.append("\n【用户长期记忆（已确认，可在回答中自然引用）】\n");
            for (String line : memoryLines) {
                prompt.append(line).append('\n');
            }
        }
        if (!citations.isEmpty()) {
            prompt.append("\n【知识库检索片段（必须优先依据这些片段回答，并在引用处标注 [序号]）】\n");
            for (int i = 0; i < citations.size(); i++) {
                CitationView citation = citations.get(i);
                prompt.append('[').append(i + 1).append("] 文档=").append(citation.docId())
                        .append(" 版本=").append(citation.revisionId());
                if (citation.headingPath() != null && !citation.headingPath().isBlank()) {
                    prompt.append(" 章节=").append(citation.headingPath());
                }
                prompt.append(" 位置=").append(citation.charStart()).append('-').append(citation.charEnd())
                        .append("\n摘录：").append(citation.excerpt()).append('\n');
            }
        }
        if ("AGENT".equals(mode)) {
            prompt.append("\n【当前模式：AGENT】请先用编号列出完成目标所需的步骤（每步注明所需工具与产物），再给出执行说明。\n");
        }
        return prompt.toString();
    }

    private ChatMessageView toView(ChatMessage message) {
        return new ChatMessageView(
                message.getMessageId(),
                message.getRole(),
                message.getContentText(),
                message.getStatus(),
                message.getModelSnapshot(),
                message.getCitations() == null ? List.of() : message.getCitations(),
                message.getMemoryRefs() == null ? List.of() : message.getMemoryRefs(),
                message.getLastSeq());
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first.trim();
        }
        return second != null && !second.isBlank() ? second.trim() : null;
    }

    private static boolean isDefaultTitle(String title) {
        return title == null || title.isBlank() || "新对话".equals(title.trim());
    }

    private static String truncate(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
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
