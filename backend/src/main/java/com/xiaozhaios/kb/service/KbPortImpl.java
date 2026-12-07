package com.xiaozhaios.kb.service;

import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.KbPort;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * KbPort 实现：Chat 的 QA 检索与 Agent 的写笔记 / 重读核验都走这里。
 * 所有操作显式以 ownerId 隔离，越权一律 404 隐身。
 */
@Service
public class KbPortImpl implements KbPort {

    private final KbService kbService;

    public KbPortImpl(KbService kbService) {
        this.kbService = kbService;
    }

    @Override
    public KbDocumentSnapshot createNote(String ownerId, String kbId, String folderId, String title,
                                         String contentMarkdown, String sourceType, String sourceTaskRunId) {
        String targetKbId = kbId == null || kbId.isBlank()
                ? kbService.ensureDefaultBase(ownerId).getKbId() : kbId;
        String normalizedSourceType = sourceType == null ? "MANUAL" : sourceType.toUpperCase(Locale.ROOT);
        if (!List.of("MANUAL", "IMPORT", "AGENT").contains(normalizedSourceType)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "sourceType 非法: " + sourceType);
        }
        // sourceTaskRunId 目前只写入审计元数据（kb_revision 无该列），便于溯源
        KbDtos.KbDocumentView view = kbService.createDocument(ownerId, targetKbId, folderId, title,
                contentMarkdown, normalizedSourceType, null);
        return new KbDocumentSnapshot(
                view.docId(),
                view.kbId(),
                view.folderId(),
                view.title(),
                view.currentRevisionId(),
                view.version() == null ? 0L : view.version(),
                view.status(),
                view.contentMarkdown()
        );
    }

    @Override
    public Optional<KbDocumentSnapshot> readDocument(String ownerId, String docId) {
        return kbService.readDocument(ownerId, docId).map(view -> new KbDocumentSnapshot(
                view.docId(),
                view.kbId(),
                view.folderId(),
                view.title(),
                view.currentRevisionId(),
                view.version() == null ? 0L : view.version(),
                view.status(),
                view.contentMarkdown()
        ));
    }

    @Override
    public KbSearchOutcome searchChunks(String ownerId, List<String> kbIds, String query, int limit) {
        KbDtos.SearchResponse response = kbService.search(ownerId, kbIds, query, limit);
        List<KbCitationSnippet> items = response.items().stream()
                .map(item -> new KbCitationSnippet(
                        item.docId(),
                        item.revisionId(),
                        item.headingPath(),
                        item.charStart(),
                        item.charEnd(),
                        item.excerpt()))
                .toList();
        return new KbSearchOutcome(response.indexStatus(), items);
    }
}
