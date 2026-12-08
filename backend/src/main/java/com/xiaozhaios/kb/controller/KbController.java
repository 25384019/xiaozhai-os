package com.xiaozhaios.kb.controller;

import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kb.parser.DocumentParserRegistry;
import com.xiaozhaios.kb.service.HybridKbSearchService;
import com.xiaozhaios.kb.service.KbGraphService;
import com.xiaozhaios.kb.service.KbService;
import com.xiaozhaios.kb.service.KbVectorIndexService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库接口：知识库 / 目录 / 文档 / 导入导出 / ngram 全文检索（带出处）。
 *
 * <p>增量能力（均保持向后兼容，未改动既有路由契约）：
 * <ul>
 *   <li>{@code POST /api/v1/kb/search/hybrid}：关键词 + 向量 RRF 混合检索，mode 明确返回检索模式；</li>
 *   <li>{@code GET /api/v1/kb/graph}：真实文档-标签-双向链接图谱；</li>
 *   <li>{@code POST /api/v1/kb/tags}、{@code GET /api/v1/kb/tags}、{@code POST /api/v1/kb/documents/{docId}/tags}；
 *       {@code GET /api/v1/kb/documents/{docId}/links}；</li>
 *   <li>{@code GET /api/v1/kb/vector/status}、{@code GET /api/v1/kb/vector/consistency}、
 *       {@code POST /api/v1/kb/vector/rebuild}：向量索引运维；</li>
 *   <li>{@code GET /api/v1/kb/parser/capabilities}：解析能力声明。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/kb")
public class KbController {

    private final KbService kbService;
    private final HybridKbSearchService hybridSearchService;
    private final KbGraphService graphService;
    private final KbVectorIndexService vectorIndexService;
    private final DocumentParserRegistry parserRegistry;

    public KbController(KbService kbService,
                        HybridKbSearchService hybridSearchService,
                        KbGraphService graphService,
                        KbVectorIndexService vectorIndexService,
                        DocumentParserRegistry parserRegistry) {
        this.kbService = kbService;
        this.hybridSearchService = hybridSearchService;
        this.graphService = graphService;
        this.vectorIndexService = vectorIndexService;
        this.parserRegistry = parserRegistry;
    }

    // ---------------------------------------------------------------- 知识库

    @GetMapping("/bases")
    public PageResponse<KbDtos.KbBaseView> listBases(@RequestParam(required = false) String cursor,
                                                     @RequestParam(required = false) Integer limit) {
        return kbService.listBases(CurrentUserContext.requireUserId(), cursor, limit);
    }

    @PostMapping("/bases")
    @ResponseStatus(HttpStatus.CREATED)
    public KbDtos.KbBaseView createBase(@RequestBody KbDtos.CreateKbBaseRequest request) {
        return kbService.createBase(CurrentUserContext.requireUserId(), request);
    }

    // ---------------------------------------------------------------- 目录

    @GetMapping("/bases/{kbId}/folders")
    public PageResponse<KbDtos.FolderView> listFolders(@PathVariable String kbId,
                                                       @RequestParam(required = false) String parentId,
                                                       @RequestParam(required = false) String cursor,
                                                       @RequestParam(required = false) Integer limit) {
        return kbService.listFolders(CurrentUserContext.requireUserId(), kbId, parentId, cursor, limit);
    }

    @PostMapping("/bases/{kbId}/folders")
    @ResponseStatus(HttpStatus.CREATED)
    public KbDtos.FolderView createFolder(@PathVariable String kbId,
                                          @RequestBody KbDtos.CreateFolderRequest request) {
        return kbService.createFolder(CurrentUserContext.requireUserId(), kbId, request);
    }

    @PatchMapping("/bases/{kbId}/folders/{folderId}")
    public KbDtos.FolderView moveFolder(@PathVariable String kbId,
                                        @PathVariable String folderId,
                                        @RequestBody KbDtos.MoveFolderRequest request) {
        return kbService.moveFolder(CurrentUserContext.requireUserId(), kbId, folderId, request);
    }

    // ---------------------------------------------------------------- 文档

    @GetMapping("/documents")
    public PageResponse<KbDtos.KbDocumentView> listDocuments(@RequestParam String kbId,
                                                             @RequestParam(required = false) String folderId,
                                                             @RequestParam(required = false) String cursor,
                                                             @RequestParam(required = false) Integer limit) {
        return kbService.listDocuments(CurrentUserContext.requireUserId(), kbId, folderId, cursor, limit);
    }

    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public KbDtos.KbDocumentView createDocument(@RequestBody KbDtos.CreateDocumentRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        return kbService.createDocument(CurrentUserContext.requireUserId(), request.kbId(), request.folderId(),
                request.title(), request.contentMarkdown(), "MANUAL", null);
    }

    @GetMapping("/documents/{docId}")
    public KbDtos.KbDocumentView getDocument(@PathVariable String docId) {
        return kbService.getDocument(CurrentUserContext.requireUserId(), docId);
    }

    @PutMapping("/documents/{docId}")
    public KbDtos.KbDocumentView updateDocument(@PathVariable String docId,
                                                @RequestBody KbDtos.UpdateDocumentRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        return kbService.updateDocument(CurrentUserContext.requireUserId(), docId,
                request.expectedVersion(), request.title(), request.contentMarkdown());
    }

    @DeleteMapping("/documents/{docId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(@PathVariable String docId) {
        kbService.deleteDocument(CurrentUserContext.requireUserId(), docId);
    }

    @PatchMapping("/documents/{docId}/location")
    public KbDtos.KbDocumentView moveDocument(@PathVariable String docId,
                                              @RequestBody KbDtos.MoveDocumentRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        return kbService.moveDocument(CurrentUserContext.requireUserId(), docId,
                request.folderId(), request.expectedVersion());
    }

    // ---------------------------------------------------------------- 导入 / 导出

    @PostMapping("/documents/import")
    public KbDtos.ImportResponse importDocument(@RequestBody KbDtos.ImportRequest request) {
        return kbService.importDocument(CurrentUserContext.requireUserId(), request);
    }

    @GetMapping("/documents/{docId}/export")
    public KbDtos.ExportResponse exportDocument(@PathVariable String docId) {
        return kbService.exportDocument(CurrentUserContext.requireUserId(), docId);
    }

    // ---------------------------------------------------------------- 检索

    @PostMapping("/search")
    public KbDtos.SearchResponse search(@RequestBody KbDtos.SearchRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        return kbService.search(CurrentUserContext.requireUserId(), request.kbIds(),
                request.query(), request.limit());
    }

    @GetMapping("/citations/resolve")
    public KbDtos.CitationSnippetView resolveCitation(@RequestParam String docId,
                                                      @RequestParam String revisionId,
                                                      @RequestParam Integer charStart,
                                                      @RequestParam Integer charEnd) {
        return kbService.resolveCitation(CurrentUserContext.requireUserId(), docId, revisionId,
                charStart, charEnd);
    }

    // ---------------------------------------------------------------- 混合检索（新增）

    @PostMapping("/search/hybrid")
    public KbDtos.HybridSearchResponse hybridSearch(@RequestBody KbDtos.HybridSearchRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        return hybridSearchService.search(CurrentUserContext.requireUserId(), request.kbIds(),
                request.query(), request.limit(), request.mode());
    }

    // ---------------------------------------------------------------- 知识图谱（新增）

    @GetMapping("/graph")
    public KbDtos.GraphView graph(@RequestParam(required = false) String kbId,
                                  @RequestParam(required = false) Integer limit) {
        return graphService.graph(CurrentUserContext.requireUserId(), kbId, limit);
    }

    // ---------------------------------------------------------------- 标签 / 链接（新增）

    @GetMapping("/tags")
    public KbDtos.PagedTags listTags() {
        List<KbDtos.TagView> tags = graphService.listTags(CurrentUserContext.requireUserId());
        return new KbDtos.PagedTags(tags, (long) tags.size());
    }

    @PostMapping("/tags")
    @ResponseStatus(HttpStatus.CREATED)
    public KbDtos.TagView createTag(@RequestBody KbDtos.CreateTagRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        var tag = graphService.createTag(CurrentUserContext.requireUserId(), request.name());
        return new KbDtos.TagView(tag.getTagId(), tag.getName());
    }

    @PostMapping("/documents/{docId}/tags")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addDocTag(@PathVariable String docId, @RequestBody KbDtos.AddDocTagRequest request) {
        if (request == null) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String ownerId = CurrentUserContext.requireUserId();
        // 服务端复核文档归属，越权统一 404
        kbService.requireDocument(ownerId, docId);
        graphService.addTagToDocument(ownerId, docId, request.tagId());
    }

    @GetMapping("/documents/{docId}/tags")
    public List<KbDtos.TagView> docTags(@PathVariable String docId) {
        String ownerId = CurrentUserContext.requireUserId();
        kbService.requireDocument(ownerId, docId);
        return graphService.tagsOfDocument(ownerId, docId);
    }

    @GetMapping("/documents/{docId}/links")
    public List<KbDtos.DocLinkView> docLinks(@PathVariable String docId) {
        String ownerId = CurrentUserContext.requireUserId();
        kbService.requireDocument(ownerId, docId);
        return graphService.linksOfDocument(ownerId, docId);
    }

    // ---------------------------------------------------------------- 向量索引运维（新增）

    @GetMapping("/vector/status")
    public KbDtos.VectorIndexStatusView vectorStatus(@RequestParam(required = false) String kbId) {
        KbVectorIndexService.KbDtosHolder.IndexStatus status =
                vectorIndexService.status(CurrentUserContext.requireUserId(), kbId);
        return new KbDtos.VectorIndexStatusView(status.enabled(), status.qdrantAvailable(),
                status.modelVersion(), status.totalRevisions(), status.indexed(), status.failed(),
                status.pending(), status.skipped(), status.byState());
    }

    @GetMapping("/vector/consistency")
    public KbDtos.ConsistencyReportView vectorConsistency(@RequestParam(required = false) String kbId) {
        KbVectorIndexService.KbDtosHolder.ConsistencyReport report =
                vectorIndexService.consistencyCheck(CurrentUserContext.requireUserId(), kbId);
        return new KbDtos.ConsistencyReportView(report.activeDocuments(), report.consistent(),
                report.missing(), report.stale());
    }

    @PostMapping("/vector/rebuild")
    public KbDtos.RebuildResultView vectorRebuild(@RequestBody(required = false) KbDtos.HybridSearchRequest request) {
        List<String> kbIds = request == null ? null : request.kbIds();
        KbVectorIndexService.KbDtosHolder.RebuildResult result =
                vectorIndexService.rebuild(CurrentUserContext.requireUserId(), kbIds);
        return new KbDtos.RebuildResultView(result.enabled(), result.totalDocuments(),
                result.indexed(), result.failed(), result.message());
    }

    /** 触发一次失败索引重试（管理员/运维手动入口）。 */
    @PostMapping("/vector/retry")
    public java.util.Map<String, Object> vectorRetry() {
        int retried = vectorIndexService.retryFailed(3);
        return java.util.Map.of("retried", retried);
    }

    // ---------------------------------------------------------------- 解析能力（新增）

    @GetMapping("/parser/capabilities")
    public KbDtos.ParserCapabilityView parserCapabilities() {
        List<String> nativeFormats = parserRegistry.nativelySupported().stream()
                .map(Enum::name).toList();
        return new KbDtos.ParserCapabilityView(nativeFormats,
                List.of("DOCX", "PDF"),
                "DOCX / PDF 当前返回 UNSUPPORTED（未引入解析库），不进行伪解析；请先转换为 TXT / MD / HTML。");
    }
}
