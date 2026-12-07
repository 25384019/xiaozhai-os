package com.xiaozhaios.chat.dto;

import java.util.List;
import java.util.Map;

/**
 * 单条消息视图，严格对齐 OpenAPI {@code chat/messages} 消息项（含 citations / memoryRefs / lastSeq）。
 */
public record ChatMessageView(
        String messageId,
        String role,
        String contentText,
        String status,
        Map<String, Object> modelSnapshot,
        List<CitationView> citations,
        List<String> memoryRefs,
        Long lastSeq
) {
}
