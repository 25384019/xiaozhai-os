package com.xiaozhaios.chat.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话视图，对齐 OpenAPI {@code chat/sessions} 列表项（额外带 createdAt/updatedAt 便于前端排序）。
 */
public record ChatSessionView(
        String sessionId,
        String title,
        String mode,
        String activeProviderId,
        String activeModel,
        List<String> boundKbIds,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
