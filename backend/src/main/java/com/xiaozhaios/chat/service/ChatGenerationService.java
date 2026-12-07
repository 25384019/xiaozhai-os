package com.xiaozhaios.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.chat.dto.CitationView;
import com.xiaozhaios.chat.entity.ChatMessage;
import com.xiaozhaios.chat.entity.ChatStreamEvent;
import com.xiaozhaios.chat.mapper.ChatMessageMapper;
import com.xiaozhaios.chat.mapper.ChatStreamEventMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.service.ModelUsageService;
import com.xiaozhaios.provider.spi.AiModelClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 对话流式生成服务（异步）。
 *
 * <p>核心链路（QA / AGENT 通用）：
 * <ol>
 *   <li>把知识库引用落为 {@code citation} 事件；</li>
 *   <li>调用 {@link AiModelClient#streamChat}，每个增量先落库 {@code chat_stream_event(seq_id++)}，
 *       再增量更新 {@code chat_message.content_text / last_seq}（先持久化再推送，保证断线重放不丢字）；</li>
 *   <li>结束写入 {@code usage} + {@code done} 事件，并把消息置 {@code COMPLETED}；</li>
 *   <li>异常/取消写入 {@code error} 事件，保留已生成部分文本，状态置 {@code INTERRUPTED} / {@code CANCELLED} / {@code FAILED}。</li>
 * </ol>
 * 取消通过内存标记 {@link #requestCancel(String)} 协作式中断，生成线程在每个分片边界检查。
 */
@Service
public class ChatGenerationService {

    private static final Logger log = LoggerFactory.getLogger(ChatGenerationService.class);

    private final ChatMessageMapper messageMapper;
    private final ChatStreamEventMapper eventMapper;
    private final ModelUsageService usageService;
    private final ExecutorService executor;
    private final Map<String, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();

    public ChatGenerationService(ChatMessageMapper messageMapper,
                                 ChatStreamEventMapper eventMapper,
                                 ModelUsageService usageService,
                                 @Qualifier("chatStreamExecutor") ExecutorService executor) {
        this.messageMapper = messageMapper;
        this.eventMapper = eventMapper;
        this.usageService = usageService;
        this.executor = executor;
    }

    /** 启动异步生成。 */
    public void start(GenerationTask task) {
        cancelFlags.put(task.messageId(), new AtomicBoolean(false));
        executor.execute(() -> run(task));
    }

    /** 请求取消；返回 true 表示确有活跃生成线程。 */
    public boolean requestCancel(String messageId) {
        AtomicBoolean flag = cancelFlags.get(messageId);
        if (flag == null) {
            return false;
        }
        flag.set(true);
        return true;
    }

    public boolean hasActiveGeneration(String messageId) {
        return cancelFlags.containsKey(messageId);
    }

    private void run(GenerationTask task) {
        String ownerId = task.ownerId();
        String messageId = task.messageId();
        StringBuilder text = new StringBuilder();
        AtomicLong seq = new AtomicLong(currentLastSeq(messageId));
        long startNs = System.nanoTime();
        try {
            // 1) 引用出处事件（先于正文，前端可提前渲染可点击出处）
            if (task.citations() != null && !task.citations().isEmpty()) {
                long citeSeq = seq.incrementAndGet();
                Map<String, Object> payload = frame(citeSeq, messageId);
                payload.put("citations", task.citations());
                persist(ownerId, messageId, citeSeq, "citation", payload);
            }
            ensureNotCancelled(messageId);

            // 2) QA 带出处：先流出一句「已检索到 N 条资料」的引导语，与 citation 事件配合
            if (task.citations() != null && !task.citations().isEmpty()) {
                String preface = "已检索到 " + task.citations().size() + " 条知识库资料，下面据此作答：\n\n";
                long prefaceSeq = seq.incrementAndGet();
                text.append(preface);
                Map<String, Object> payload = frame(prefaceSeq, messageId);
                payload.put("delta", preface);
                payload.put("text", preface);
                payload.put("index", -1);
                persist(ownerId, messageId, prefaceSeq, "delta", payload);
                updateContent(messageId, text.toString(), prefaceSeq, null);
            }

            // 3) 逐分片落盘 + 推送（先持久化再推送，断线可完整重放）
            AiModelClient.ChatCompletionResult result = task.client().streamChat(
                    task.endpoint(), task.request(), chunk -> {
                        ensureNotCancelled(messageId);
                        if (chunk == null || chunk.deltaText() == null || chunk.deltaText().isEmpty()) {
                            return;
                        }
                        paceMockChunk(task);
                        String delta = chunk.deltaText();
                        long chunkSeq = seq.incrementAndGet();
                        text.append(delta);
                        Map<String, Object> payload = frame(chunkSeq, messageId);
                        payload.put("delta", delta);
                        payload.put("text", delta);
                        payload.put("index", chunk.index());
                        persist(ownerId, messageId, chunkSeq, "delta", payload);
                        updateContent(messageId, text.toString(), chunkSeq, null);
                    });

            // 正文以「已落盘的增量累积」为准（含出处引导语），避免覆盖丢字
            String fullText = text.length() > 0
                    ? text.toString()
                    : (result != null && result.fullText() != null ? result.fullText() : "");
            long firstTokenMs = result == null ? 0L : result.firstTokenLatencyMs();
            long totalMs = result == null
                    ? Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L)
                    : result.totalLatencyMs();
            String finishReason = result == null ? "stop" : result.finishReason();

            // 4) usage + done 事件
            Map<String, Object> usagePayload = frame(seq.incrementAndGet(), messageId);
            Long promptTokens = result == null ? null : result.promptTokens();
            Long completionTokens = result == null ? null : result.completionTokens();
            boolean estimated = result != null && result.estimated();
            usagePayload.put("promptTokens", promptTokens);
            usagePayload.put("completionTokens", completionTokens);
            usagePayload.put("estimated", estimated);
            usagePayload.put("latencyFirstTokenMs", firstTokenMs);
            usagePayload.put("latencyTotalMs", totalMs);
            persist(ownerId, messageId, seq.get(), "usage", usagePayload);

            Map<String, Object> donePayload = frame(seq.incrementAndGet(), messageId);
            donePayload.put("finishReason", finishReason);
            Map<String, Object> usage = new LinkedHashMap<>();
            usage.put("promptTokens", promptTokens);
            usage.put("completionTokens", completionTokens);
            usage.put("estimated", estimated);
            donePayload.put("usage", usage);
            persist(ownerId, messageId, seq.get(), "done", donePayload);

            String requestId = usageService.record(ownerId, task.providerId(), task.modelName(),
                    promptTokens, completionTokens, estimated, firstTokenMs, totalMs,
                    finishReason, messageId, null);
            updateContent(messageId, fullText, seq.get(), requestId);
            updateStatus(messageId, "COMPLETED");
        } catch (StreamCancelledException cancelled) {
            failGracefully(task, text, seq, "CANCELLED",
                    "CANCELLED", "用户已取消本次生成", startNs);
        } catch (BizException biz) {
            boolean cancelled = isCancelled(messageId);
            failGracefully(task, text, seq,
                    cancelled ? "CANCELLED" : "INTERRUPTED",
                    cancelled ? "CANCELLED" : biz.getErrorCode().name(),
                    biz.getMessage(), startNs);
        } catch (RuntimeException unexpected) {
            log.error("对话生成异常 [messageId={}]", messageId, unexpected);
            failGracefully(task, text, seq, "FAILED", "INTERNAL_ERROR",
                    "生成过程发生内部异常", startNs);
        } finally {
            cancelFlags.remove(messageId);
        }
    }

    private void failGracefully(GenerationTask task, StringBuilder text, AtomicLong seq,
                                String status, String reasonCode, String detail, long startNs) {
        String messageId = task.messageId();
        try {
            long errSeq = seq.incrementAndGet();
            Map<String, Object> payload = frame(errSeq, messageId);
            payload.put("reasonCode", reasonCode);
            payload.put("message", detail);
            payload.put("partialSaved", true);
            persist(task.ownerId(), messageId, errSeq, "error", payload);

            long latency = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            usageService.record(task.ownerId(), task.providerId(), task.modelName(),
                    null, null, false, 0L, latency,
                    "cancelled".equalsIgnoreCase(reasonCode) ? "cancelled" : "error",
                    messageId, null);
            updateContent(messageId, text.toString(), seq.get(), null);
            updateStatus(messageId, status);
        } catch (RuntimeException ex) {
            log.error("落盘失败终态异常 [messageId={}]", messageId, ex);
        }
    }

    private void persist(String ownerId, String messageId, long seq, String eventType,
                         Map<String, Object> payload) {
        // 载荷内冗余一份事件类型（delta/citation/usage/done/error），便于前端做兼容判断
        payload.putIfAbsent("type", eventType);
        ChatStreamEvent event = new ChatStreamEvent();
        event.setEventId(IdGenerator.nextId("cse_"));
        event.setOwnerId(ownerId);
        event.setMessageId(messageId);
        event.setSeqId(seq);
        event.setEventType(eventType);
        event.setPayload(payload);
        event.setCreatedAt(utcNow());
        eventMapper.insert(event);
    }

    private long currentLastSeq(String messageId) {
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null || message.getLastSeq() == null) {
            return 0L;
        }
        return message.getLastSeq();
    }

    private void updateContent(String messageId, String contentText, long lastSeq, String usageRequestId) {
        ChatMessage update = new ChatMessage();
        update.setMessageId(messageId);
        update.setContentText(contentText);
        update.setLastSeq(lastSeq);
        update.setUsageRequestId(usageRequestId);
        update.setUpdatedAt(utcNow());
        messageMapper.updateById(update);
    }

    private void updateStatus(String messageId, String status) {
        ChatMessage update = new ChatMessage();
        update.setMessageId(messageId);
        update.setStatus(status);
        update.setUpdatedAt(utcNow());
        messageMapper.updateById(update);
    }

    /**
     * Mock 供应商在进程内瞬间产出全部分片，这里按 60ms/片 节流，模拟真实 token 流速：
     * 既让前端打字机效果可观察，也让「取消生成」可被真实演示。
     */
    private static void paceMockChunk(GenerationTask task) {
        if (!Boolean.TRUE.equals(task.endpoint().mock())) {
            return;
        }
        try {
            Thread.sleep(60L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StreamCancelledException();
        }
    }

    private void ensureNotCancelled(String messageId) {
        if (isCancelled(messageId)) {
            throw new StreamCancelledException();
        }
    }

    private boolean isCancelled(String messageId) {
        AtomicBoolean flag = cancelFlags.get(messageId);
        return flag != null && flag.get();
    }

    private static Map<String, Object> frame(long seq, String messageId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("seq", seq);
        payload.put("messageId", messageId);
        return payload;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /** 生成任务入参。 */
    public record GenerationTask(
            String ownerId,
            String messageId,
            String providerId,
            String modelName,
            AiModelClient client,
            AiModelClient.ProviderEndpoint endpoint,
            AiModelClient.ChatRequest request,
            List<CitationView> citations
    ) {
    }

    /** 协作式取消信号（仅在生成线程内部流转）。 */
    static final class StreamCancelledException extends RuntimeException {
        StreamCancelledException() {
            super("stream cancelled");
        }
    }
}
