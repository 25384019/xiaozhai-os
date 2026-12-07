package com.xiaozhaios.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.chat.entity.ChatMessage;
import com.xiaozhaios.chat.entity.ChatStreamEvent;
import com.xiaozhaios.chat.mapper.ChatMessageMapper;
import com.xiaozhaios.chat.mapper.ChatStreamEventMapper;
import com.xiaozhaios.kernel.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * 对话 SSE 推送服务。
 *
 * <p>设计要点：
 * <ul>
 *   <li>帧格式对齐 {@code frontend/src/api/sse.ts}：{@code id:<seq>} / {@code event:<type>} / {@code data:<json>} + 空行分隔；</li>
 *   <li>先按 {@code seq_id > afterSeq} 增量重放 {@code chat_stream_event}（支持 {@code Last-Event-ID} / {@code ?afterSeq=}），
 *       再按 120ms 轮询继续推送新落盘事件；</li>
 *   <li>消息进入终态且已推完 {@code last_seq} 后关闭流；每 15 秒发一次 {@code : ping} 注释心跳防代理断开。</li>
 * </ul>
 */
@Service
public class ChatStreamService {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamService.class);

    private static final long EMITTER_TIMEOUT_MS = 300_000L;
    private static final long POLL_INTERVAL_MS = 120L;
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;
    private static final int BATCH_SIZE = 200;
    private static final Set<String> TERMINAL_STATUSES =
            Set.of("COMPLETED", "CANCELLED", "INTERRUPTED", "FAILED");

    private final ChatMessageMapper messageMapper;
    private final ChatStreamEventMapper eventMapper;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;

    public ChatStreamService(ChatMessageMapper messageMapper,
                             ChatStreamEventMapper eventMapper,
                             ObjectMapper objectMapper,
                             @Qualifier("chatSseExecutor") ExecutorService executor) {
        this.messageMapper = messageMapper;
        this.eventMapper = eventMapper;
        this.objectMapper = objectMapper;
        this.executor = executor;
    }

    /**
     * 打开某条助手消息的 SSE 流。
     *
     * @param afterSeq 客户端已消费的最大序号（{@code Last-Event-ID} 优先，其次 {@code ?afterSeq=}）
     */
    public SseEmitter open(String ownerId, String messageId, Long afterSeq) {
        ChatMessage message = messageMapper.selectOne(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getMessageId, messageId)
                .eq(ChatMessage::getOwnerId, ownerId));
        if (message == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        long startSeq = afterSeq == null || afterSeq < 0 ? 0L : afterSeq;
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        executor.execute(() -> pump(emitter, messageId, startSeq));
        return emitter;
    }

    private void pump(SseEmitter emitter, String messageId, long startSeq) {
        long lastSent = startSeq;
        long lastHeartbeat = System.currentTimeMillis();
        try {
            while (true) {
                List<ChatStreamEvent> rows = eventMapper.selectList(new LambdaQueryWrapper<ChatStreamEvent>()
                        .eq(ChatStreamEvent::getMessageId, messageId)
                        .gt(ChatStreamEvent::getSeqId, lastSent)
                        .orderByAsc(ChatStreamEvent::getSeqId)
                        .last("LIMIT " + BATCH_SIZE));
                if (!rows.isEmpty()) {
                    for (ChatStreamEvent row : rows) {
                        sendEvent(emitter, row);
                        lastSent = row.getSeqId() == null ? lastSent : row.getSeqId();
                    }
                    lastHeartbeat = System.currentTimeMillis();
                    continue;
                }
                ChatMessage message = messageMapper.selectById(messageId);
                if (message == null) {
                    break;
                }
                long latestSeq = message.getLastSeq() == null ? 0L : message.getLastSeq();
                if (isTerminal(message.getStatus()) && lastSent >= latestSeq) {
                    break;
                }
                long now = System.currentTimeMillis();
                if (now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
                    emitter.send(SseEmitter.event().comment("ping"));
                    lastHeartbeat = now;
                }
                Thread.sleep(POLL_INTERVAL_MS);
            }
            emitter.complete();
        } catch (IOException | IllegalStateException ex) {
            // 客户端主动断开 / 容器回收：静默结束
            log.debug("SSE 连接关闭 [messageId={}]: {}", messageId, ex.getMessage());
            emitter.completeWithError(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            emitter.complete();
        }
    }

    private void sendEvent(SseEmitter emitter, ChatStreamEvent row) throws IOException {
        Map<String, Object> payload = row.getPayload() == null ? Map.of() : row.getPayload();
        String json = objectMapper.writeValueAsString(payload);
        emitter.send(SseEmitter.event()
                .id(String.valueOf(row.getSeqId()))
                .name(sseEventName(row.getEventType()))
                .data(json));
    }

    /**
     * DB 事件类型 → 对外 SSE 事件名（对齐 API-05-04 事件协议）。
     * delta→text.delta；citation→citation.attached；usage→usage；
     * done→stream.completed；error→stream.interrupted。
     */
    static String sseEventName(String eventType) {
        if (eventType == null) {
            return "message";
        }
        return switch (eventType.toLowerCase(Locale.ROOT)) {
            case "delta" -> "text.delta";
            case "citation" -> "citation.attached";
            case "usage" -> "usage";
            case "done" -> "stream.completed";
            case "error" -> "stream.interrupted";
            default -> eventType;
        };
    }

    private static boolean isTerminal(String status) {
        return status != null && TERMINAL_STATUSES.contains(status);
    }
}
