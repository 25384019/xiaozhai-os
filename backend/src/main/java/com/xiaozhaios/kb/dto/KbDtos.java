package com.xiaozhaios.kb.dto;

import java.util.List;

/**
 * kb 模块请求 / 响应体（字段严格对齐 OpenAPI）。
 */
public final class KbDtos {

    private KbDtos() {
    }

    public record KbBaseView(String kbId, String name, String description) {
    }

    public record CreateKbBaseRequest(String name, String description) {
    }

    public record FolderView(String folderId, String kbId, String parentId, String name) {
    }

    public record CreateFolderRequest(String name, String parentId) {
    }

    public record MoveFolderRequest(String parentId) {
    }

    public record KbDocumentView(
            String docId,
            String kbId,
            String folderId,
            String title,
            String currentRevisionId,
            Long version,
            String status,
            String sourceFileId,
            String contentMarkdown
    ) {
    }

    public record CreateDocumentRequest(String kbId, String folderId, String title, String contentMarkdown) {
    }

    public record UpdateDocumentRequest(Long expectedVersion, String title, String contentMarkdown) {
    }

    public record MoveDocumentRequest(String folderId, Long expectedVersion) {
    }

    public record SearchRequest(List<String> kbIds, String query, Integer limit) {
    }

    public record CitationSnippetView(
            String docId,
            String docTitle,
            String revisionId,
            String headingPath,
            int charStart,
            int charEnd,
            String excerpt
    ) {
    }

    public record SearchResponse(String indexStatus, List<CitationSnippetView> items) {
    }

    public record ImportRequest(String kbId, String folderId, String fileId, String title,
                                String mode, String sourceHash) {
    }

    public record ImportResponse(String previewMarkdown, String title, String sourceHash,
                                 KbDocumentView document) {
    }

    public record ExportResponse(String title, String markdown, String sourceFileId, String revisionId) {
    }
}
