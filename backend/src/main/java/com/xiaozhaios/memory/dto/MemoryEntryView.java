package com.xiaozhaios.memory.dto;

import java.time.LocalDateTime;

/**
 * 长期记忆视图，严格对齐 OpenAPI {@code MemoryEntry}。
 */
public record MemoryEntryView(
        String memoryId,
        String category,
        String topicKey,
        String scope,
        String contentText,
        String status,
        Boolean allowExternalSend,
        Boolean isSensitive,
        Long version,
        String sourceType,
        String sourceRefId,
        LocalDateTime validFrom,
        LocalDateTime validTo,
        String statementType
) {
}
