package com.xiaozhaios.chat.dto;

/**
 * 提交消息响应（HTTP 202 Accepted），对齐 OpenAPI：
 * {@code {messageId, taskRunId, streamUrl}}。
 */
public record ChatSendResponse(
        String messageId,
        String taskRunId,
        String streamUrl
) {
}
