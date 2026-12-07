package com.xiaozhaios.memory.dto;

import java.time.LocalDateTime;

/**
 * 编辑 / 裁决长期记忆请求，对齐 OpenAPI {@code PATCH /api/v1/memories/{memoryId}}。
 *
 * @param expectedVersion   乐观锁版本号（必填）
 * @param action            CORRECT | CONFIRM | REJECT | SUPERSEDE | REVOKE_EXTERNAL_SEND
 * @param allowExternalSend 敏感外发开关（前端 MemoryView 使用）
 */
public record MemoryPatchRequest(
        Long expectedVersion,
        String contentText,
        String action,
        String replacedMemoryId,
        LocalDateTime validFrom,
        LocalDateTime validTo,
        Boolean allowExternalSend
) {
}
