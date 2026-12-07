package com.xiaozhaios.chat.dto;

import java.util.List;

/**
 * 提交对话消息请求，对齐 OpenAPI {@code POST /api/v1/chat/sessions/{sessionId}/messages}。
 *
 * @param content 用户输入内容
 * @param mode    QA | AGENT（缺省沿用会话模式）
 * @param kbIds   本轮临时绑定的知识库（缺省沿用会话绑定）
 */
public record ChatSendRequest(
        String content,
        String mode,
        List<String> kbIds,
        String providerId,
        String model,
        List<String> grantIds,
        List<String> fileIds,
        Integer maxSteps,
        Integer maxModelCalls,
        Integer timeoutSec
) {
}
