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

    public record SearchResponse(String indexStatus, String mode, List<CitationSnippetView> items) {
    }

    /** 混合检索请求（新增可选字段：mode=KEYWORD|HYBRID，缺省 KEYWORD 保持旧行为）。 */
    public record HybridSearchRequest(List<String> kbIds, String query, Integer limit, String mode) {
    }

    /** 混合检索单条结果：带来源文档、内容版本（revisionId）与命中通道，禁止伪装来源。 */
    public record HybridHitView(
            String docId,
            String docTitle,
            String revisionId,
            String headingPath,
            int charStart,
            int charEnd,
            String excerpt,
            List<String> channels,
            Double score
    ) {
    }

    /** 混合检索响应：mode 明确告知实际使用的检索模式。 */
    public record HybridSearchResponse(
            SearchMode mode,
            String indexStatus,
            String modelVersion,
            List<HybridHitView> items
    ) {
    }

    /** 检索模式枚举（与 kb.vector.SearchMode 对应，避免 DTO 依赖内部包）。 */
    public enum SearchMode {
        KEYWORD,
        HYBRID,
        KEYWORD_FALLBACK
    }

    // ---------------------------------------------------------------- 知识图谱

    /** 图谱节点：真实文档或标签。 */
    public record GraphNode(
            String id,
            String type,
            String label,
            String docId,
            Integer weight
    ) {
    }

    /** 图谱边：文档-标签（DOC_TAG）或文档-文档双向链接（DOC_LINK）。 */
    public record GraphEdge(
            String id,
            String source,
            String target,
            String type,
            Integer weight
    ) {
    }

    /** 图谱视图：节点 + 边，均来自真实文档-标签-双向链接关系。 */
    public record GraphView(
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            int documentCount,
            int tagCount
    ) {
    }

    // ---------------------------------------------------------------- 向量索引运维

    /** 向量索引状态视图。 */
    public record VectorIndexStatusView(
            boolean enabled,
            boolean qdrantAvailable,
            String modelVersion,
            int totalRevisions,
            int indexed,
            int failed,
            int pending,
            int skipped,
            java.util.Map<String, Integer> byState
    ) {
    }

    /** 一致性核对报告。 */
    public record ConsistencyReportView(
            int activeDocuments,
            int consistent,
            List<String> missing,
            List<String> stale
    ) {
    }

    /** 全量重建结果。 */
    public record RebuildResultView(
            boolean enabled,
            int totalDocuments,
            int indexed,
            int failed,
            String message
    ) {
    }

    /** 文档解析能力声明。 */
    public record ParserCapabilityView(
            List<String> nativeFormats,
            List<String> unsupportedFormats,
            String note
    ) {
    }

    // ---------------------------------------------------------------- 标签 / 链接

    /** 标签视图。 */
    public record TagView(String tagId, String name) {
    }

    /** 创建标签请求。 */
    public record CreateTagRequest(String name) {
    }

    /** 文档打标签请求。 */
    public record AddDocTagRequest(String docId, String tagId) {
    }

    /** 文档链接视图（OUT=出链，IN=入链）。 */
    public record DocLinkView(String sourceDocId, String targetDocId, String targetTitle, String direction) {
    }

    /** 标签列表响应（保持简单契约）。 */
    public record PagedTags(List<TagView> items, Long total) {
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
