package com.xiaozhaios.chat.dto;

import java.util.List;
import java.util.Map;

/**
 * 单条消息视图，严格对齐 OpenAPI {@code chat/messages} 消息项（含 citations / memoryRefs / lastSeq）。
 *
 * <p>AC-CHAT-004：{@code taskRunId} 为 additive 字段——AGENT 模式下助手消息关联的
 * 后台任务 ID（对应 {@code chat_message.linked_task_run_id}），QA 模式恒为 {@code null}。
 * 只新增字段，不改既有字段语义与顺序。</p>
 */
public record ChatMessageView(
        String messageId,
        String role,
        String contentText,
        String status,
        Map<String, Object> modelSnapshot,
        List<CitationView> citations,
        List<String> memoryRefs,
        Long lastSeq,
        String taskRunId
) {
}
