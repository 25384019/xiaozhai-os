package com.xiaozhaios.chat.dto;

import java.util.List;

/**
 * 创建会话请求，对齐 OpenAPI {@code POST /api/v1/chat/sessions}。
 */
public record ChatSessionCreateRequest(
        String title,
        String mode,
        String providerId,
        String model,
        List<String> kbIds
) {
}
