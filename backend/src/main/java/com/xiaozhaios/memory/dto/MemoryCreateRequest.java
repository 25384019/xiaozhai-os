package com.xiaozhaios.memory.dto;

import java.time.LocalDateTime;

/**
 * 创建长期记忆请求，对齐 OpenAPI {@code POST /api/v1/memories} 请求体。
 *
 * @param confirmed 用户是否已明确确认：true → CONFIRMED；false → CANDIDATE
 */
public record MemoryCreateRequest(
        String category,
        String topicKey,
        String scope,
        String contentText,
        Boolean confirmed,
        Boolean allowExternalSend,
        String statementType,
        String sourceType,
        String sourceRefId,
        LocalDateTime validFrom,
        LocalDateTime validTo
) {
}
