package com.xiaozhaios.chat.dto;

/**
 * 知识库引用出处，严格对齐 OpenAPI / 前端 {@code CitationSnippet}。
 * 由 {@code KbPort.KbCitationSnippet} 转换而来，落 {@code chat_message.citations_json} 并下发 {@code citation.attached} 事件。
 */
public record CitationView(
        String docId,
        String revisionId,
        String headingPath,
        int charStart,
        int charEnd,
        String excerpt
) {
}
