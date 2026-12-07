package com.xiaozhaios.kb.controller;

import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kb.service.KbService;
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

/**
 * 知识库接口：知识库 / 目录 / 文档 / 导入导出 / ngram 全文检索（带出处）。
 */
@RestController
@RequestMapping("/api/v1/kb")
public class KbController {

    private final KbService kbService;

    public KbController(KbService kbService) {
        this.kbService = kbService;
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
}
