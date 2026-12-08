package com.xiaozhaios.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kb.entity.KbBase;
import com.xiaozhaios.kb.entity.KbChunk;
import com.xiaozhaios.kb.entity.KbDocument;
import com.xiaozhaios.kb.entity.KbFolder;
import com.xiaozhaios.kb.entity.KbRevision;
import com.xiaozhaios.kb.mapper.KbBaseMapper;
import com.xiaozhaios.kb.mapper.KbChunkMapper;
import com.xiaozhaios.kb.mapper.KbDocumentMapper;
import com.xiaozhaios.kb.mapper.KbFolderMapper;
import com.xiaozhaios.kb.mapper.KbRevisionMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.kb.parser.DocumentFormat;
import com.xiaozhaios.kb.parser.DocumentParser;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 知识库服务：知识库 / 目录（无环移动） / 文档与不可变修订 / ngram 全文检索（带出处）。
 * 所有方法都显式接收 ownerId，便于 Agent 后台线程通过 KbPort 复用（不依赖 ThreadLocal）。
 */
@Service
public class KbService {

    /** 导入文件大小上限（P0 演示足够） */
    private static final long MAX_IMPORT_BYTES = 5L * 1024 * 1024;

    private final KbBaseMapper baseMapper;
    private final KbFolderMapper folderMapper;
    private final KbDocumentMapper documentMapper;
    private final KbRevisionMapper revisionMapper;
    private final KbChunkMapper chunkMapper;
    private final FilePort filePort;
    private final AuditPort auditPort;
    private final KbVectorIndexService vectorIndexService;
    private final KbGraphService graphService;
    private final com.xiaozhaios.kb.parser.DocumentParserRegistry parserRegistry;

    public KbService(KbBaseMapper baseMapper,
                     KbFolderMapper folderMapper,
                     KbDocumentMapper documentMapper,
                     KbRevisionMapper revisionMapper,
                     KbChunkMapper chunkMapper,
                     FilePort filePort,
                     AuditPort auditPort,
                     KbVectorIndexService vectorIndexService,
                     KbGraphService graphService,
                     com.xiaozhaios.kb.parser.DocumentParserRegistry parserRegistry) {
        this.baseMapper = baseMapper;
        this.folderMapper = folderMapper;
        this.documentMapper = documentMapper;
        this.revisionMapper = revisionMapper;
        this.chunkMapper = chunkMapper;
        this.filePort = filePort;
        this.auditPort = auditPort;
        this.vectorIndexService = vectorIndexService;
        this.graphService = graphService;
        this.parserRegistry = parserRegistry;
    }

    public static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- 知识库

    public PageResponse<KbDtos.KbBaseView> listBases(String ownerId, String cursor, Integer limit) {
        List<KbBase> rows = baseMapper.selectList(Wrappers.<KbBase>lambdaQuery()
                .eq(KbBase::getOwnerId, ownerId)
                .eq(KbBase::getStatus, "ACTIVE")
                .orderByDesc(KbBase::getCreatedAt));
        List<KbDtos.KbBaseView> views = rows.stream()
                .map(row -> new KbDtos.KbBaseView(row.getKbId(), row.getName(), row.getDescription()))
                .toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public KbDtos.KbBaseView createBase(String ownerId, KbDtos.CreateKbBaseRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "知识库名称不能为空");
        }
        String name = request.name().trim();
        if (name.length() > 128) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "知识库名称不能超过 128 字符");
        }
        KbBase base = new KbBase();
        base.setKbId(IdGenerator.nextId("kbb_"));
        base.setOwnerId(ownerId);
        base.setName(name);
        base.setDescription(request.description());
        base.setStatus("ACTIVE");
        baseMapper.insert(base);
        recordAudit(ownerId, "kb.base.create", "KB_BASE", base.getKbId(), Map.of("name", name));
        return new KbDtos.KbBaseView(base.getKbId(), base.getName(), base.getDescription());
    }

    /**
     * 解析默认知识库：优先返回用户已有 ACTIVE 知识库，没有则懒创建。
     * 供 Agent 通过 KbPort 写笔记时在未显式指定 kbId 的情况下兜底。
     */
    @Transactional
    public KbBase ensureDefaultBase(String ownerId) {
        List<KbBase> bases = baseMapper.selectList(Wrappers.<KbBase>lambdaQuery()
                .eq(KbBase::getOwnerId, ownerId)
                .eq(KbBase::getStatus, "ACTIVE")
                .orderByAsc(KbBase::getCreatedAt));
        if (!bases.isEmpty()) {
            return bases.get(0);
        }
        KbBase base = new KbBase();
        base.setKbId(IdGenerator.nextId("kbb_"));
        base.setOwnerId(ownerId);
        base.setName("我的知识库");
        base.setDescription("系统自动创建的默认知识库");
        base.setStatus("ACTIVE");
        baseMapper.insert(base);
        return base;
    }

    public KbBase requireBase(String ownerId, String kbId) {
        KbBase base = kbId == null ? null : baseMapper.selectById(kbId);
        if (base == null || !Objects.equals(ownerId, base.getOwnerId()) || !"ACTIVE".equals(base.getStatus())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return base;
    }

    // ---------------------------------------------------------------- 目录

    public PageResponse<KbDtos.FolderView> listFolders(String ownerId, String kbId, String parentId,
                                                       String cursor, Integer limit) {
        requireBase(ownerId, kbId);
        List<KbFolder> rows = folderMapper.selectList(Wrappers.<KbFolder>lambdaQuery()
                .eq(KbFolder::getOwnerId, ownerId)
                .eq(KbFolder::getKbId, kbId)
                .eq(parentId != null && !parentId.isBlank(), KbFolder::getParentId, parentId)
                .orderByAsc(KbFolder::getName));
        List<KbDtos.FolderView> views = rows.stream()
                .map(row -> new KbDtos.FolderView(row.getFolderId(), row.getKbId(), row.getParentId(), row.getName()))
                .toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public KbDtos.FolderView createFolder(String ownerId, String kbId, KbDtos.CreateFolderRequest request) {
        requireBase(ownerId, kbId);
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "目录名称不能为空");
        }
        String name = request.name().trim();
        String parentId = blankToNull(request.parentId());
        if (parentId != null) {
            requireFolder(ownerId, kbId, parentId);
        }
        KbFolder folder = new KbFolder();
        folder.setFolderId(IdGenerator.nextId("kbf_"));
        folder.setOwnerId(ownerId);
        folder.setKbId(kbId);
        folder.setParentId(parentId);
        folder.setParentKey(parentId == null ? "ROOT" : parentId);
        folder.setName(name);
        try {
            folderMapper.insert(folder);
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.CONFLICT, "同目录下已存在同名目录");
        }
        return new KbDtos.FolderView(folder.getFolderId(), folder.getKbId(), folder.getParentId(), folder.getName());
    }

    @Transactional
    public KbDtos.FolderView moveFolder(String ownerId, String kbId, String folderId,
                                        KbDtos.MoveFolderRequest request) {
        requireBase(ownerId, kbId);
        KbFolder folder = requireFolder(ownerId, kbId, folderId);
        String newParentId = request == null ? null : blankToNull(request.parentId());
        if (newParentId != null) {
            if (newParentId.equals(folderId)) {
                throw new BizException(ErrorCode.CONFLICT, "目录不能移动到自身之下");
            }
            requireFolder(ownerId, kbId, newParentId);
            // 环检测：沿新父目录向上走，若遇到自身则拒绝
            String cursor = newParentId;
            int guard = 0;
            while (cursor != null && guard++ < 200) {
                if (cursor.equals(folderId)) {
                    throw new BizException(ErrorCode.CONFLICT, "移动会形成目录环");
                }
                KbFolder parent = folderMapper.selectById(cursor);
                if (parent == null) {
                    break;
                }
                cursor = parent.getParentId();
            }
        }
        folder.setParentId(newParentId);
        folder.setParentKey(newParentId == null ? "ROOT" : newParentId);
        try {
            folderMapper.updateById(folder);
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.CONFLICT, "目标目录下已存在同名目录");
        }
        return new KbDtos.FolderView(folder.getFolderId(), folder.getKbId(), folder.getParentId(), folder.getName());
    }

    public KbFolder requireFolder(String ownerId, String kbId, String folderId) {
        KbFolder folder = folderId == null ? null : folderMapper.selectById(folderId);
        if (folder == null || !Objects.equals(ownerId, folder.getOwnerId())
                || !Objects.equals(kbId, folder.getKbId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return folder;
    }

    // ---------------------------------------------------------------- 文档读取

    public PageResponse<KbDtos.KbDocumentView> listDocuments(String ownerId, String kbId, String folderId,
                                                             String cursor, Integer limit) {
        requireBase(ownerId, kbId);
        List<KbDocument> rows = documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                .eq(KbDocument::getOwnerId, ownerId)
                .eq(KbDocument::getKbId, kbId)
                .eq(KbDocument::getStatus, "ACTIVE")
                .eq(folderId != null && !folderId.isBlank(), KbDocument::getFolderId, folderId)
                .orderByDesc(KbDocument::getUpdatedAt));
        List<KbDtos.KbDocumentView> views = rows.stream()
                .map(doc -> new KbDtos.KbDocumentView(doc.getDocId(), doc.getKbId(), doc.getFolderId(),
                        doc.getTitle(), doc.getCurrentRevisionId(), doc.getVersion(), doc.getStatus(),
                        doc.getSourceFileId(), null))
                .toList();
        return Paging.slice(views, cursor, limit);
    }

    public KbDtos.KbDocumentView getDocument(String ownerId, String docId) {
        KbDocument doc = requireDocument(ownerId, docId);
        return toView(doc, contentOf(doc));
    }

    public Optional<KbDtos.KbDocumentView> readDocument(String ownerId, String docId) {
        KbDocument doc = docId == null ? null : documentMapper.selectById(docId);
        if (doc == null || !Objects.equals(ownerId, doc.getOwnerId()) || !"ACTIVE".equals(doc.getStatus())) {
            return Optional.empty();
        }
        return Optional.of(toView(doc, contentOf(doc)));
    }

    public KbDocument requireDocument(String ownerId, String docId) {
        KbDocument doc = docId == null ? null : documentMapper.selectById(docId);
        if (doc == null || !Objects.equals(ownerId, doc.getOwnerId()) || !"ACTIVE".equals(doc.getStatus())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return doc;
    }

    private String contentOf(KbDocument doc) {
        if (doc.getCurrentRevisionId() == null) {
            return "";
        }
        KbRevision revision = revisionMapper.selectById(doc.getCurrentRevisionId());
        return revision == null || revision.getContentMarkdown() == null ? "" : revision.getContentMarkdown();
    }

    // ---------------------------------------------------------------- 文档写入

    @Transactional
    public KbDtos.KbDocumentView createDocument(String ownerId, String kbId, String folderId, String title,
                                                String contentMarkdown, String sourceType, String sourceFileId) {
        requireBase(ownerId, kbId);
        String normalizedTitle = requireTitle(title);
        String targetFolder = blankToNull(folderId);
        if (targetFolder != null) {
            requireFolder(ownerId, kbId, targetFolder);
        }
        String content = contentMarkdown == null ? "" : contentMarkdown;

        KbDocument doc = new KbDocument();
        doc.setDocId(IdGenerator.nextId("doc_"));
        doc.setOwnerId(ownerId);
        doc.setKbId(kbId);
        doc.setFolderId(targetFolder);
        doc.setTitle(normalizedTitle);
        doc.setSourceFileId(blankToNull(sourceFileId));
        doc.setVersion(1L);
        doc.setStatus("ACTIVE");
        doc.setIsStarred(false);
        documentMapper.insert(doc);

        KbRevision revision = createRevision(doc, 1, content, normalizeSourceType(sourceType));
        doc.setCurrentRevisionId(revision.getRevisionId());
        documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getDocId, doc.getDocId())
                .set(KbDocument::getCurrentRevisionId, revision.getRevisionId())
                .set(KbDocument::getUpdatedAt, utcNow()));

        recordAudit(ownerId, "kb.document.create", "KB_DOCUMENT", doc.getDocId(),
                Map.of("title", normalizedTitle, "sourceType", normalizeSourceType(sourceType)));
        // 可选语义索引：未启用时内部直接返回，不影响主流程
        vectorIndexService.indexRevision(doc, revision);
        graphService.onDocumentSaved(ownerId, kbId, doc.getDocId(), content);
        return toView(doc, content);
    }

    @Transactional
    public KbDtos.KbDocumentView updateDocument(String ownerId, String docId, Long expectedVersion,
                                                String title, String contentMarkdown) {
        if (expectedVersion == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "expectedVersion 不能为空");
        }
        KbDocument doc = requireDocument(ownerId, docId);
        String normalizedTitle = requireTitle(title);
        if (!Objects.equals(expectedVersion, doc.getVersion())) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        String content = contentMarkdown == null ? "" : contentMarkdown;

        int updated = documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getDocId, docId)
                .eq(KbDocument::getVersion, expectedVersion)
                .eq(KbDocument::getStatus, "ACTIVE")
                .set(KbDocument::getTitle, normalizedTitle)
                .set(KbDocument::getVersion, expectedVersion + 1)
                .set(KbDocument::getUpdatedAt, utcNow()));
        if (updated != 1) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }

        Long revisionCount = revisionMapper.selectCount(Wrappers.<KbRevision>lambdaQuery()
                .eq(KbRevision::getDocId, docId));
        int nextNo = (revisionCount == null ? 0 : revisionCount.intValue()) + 1;
        KbRevision revision = createRevision(doc, nextNo, content, "MANUAL");
        documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getDocId, docId)
                .set(KbDocument::getCurrentRevisionId, revision.getRevisionId()));

        doc.setTitle(normalizedTitle);
        doc.setVersion(expectedVersion + 1);
        doc.setCurrentRevisionId(revision.getRevisionId());
        recordAudit(ownerId, "kb.document.update", "KB_DOCUMENT", docId,
                Map.of("title", normalizedTitle, "revisionNo", nextNo));
        // 增量更新向量：内部先按 docId 清理旧向量，只保留当前修订
        vectorIndexService.indexRevision(doc, revision);
        graphService.onDocumentSaved(ownerId, doc.getKbId(), docId, content);
        return toView(doc, content);
    }

    @Transactional
    public void deleteDocument(String ownerId, String docId) {
        KbDocument doc = requireDocument(ownerId, docId);
        int updated = documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getDocId, doc.getDocId())
                .eq(KbDocument::getStatus, "ACTIVE")
                .set(KbDocument::getStatus, "DELETED")
                .set(KbDocument::getDeletedAt, utcNow())
                .set(KbDocument::getUpdatedAt, utcNow()));
        if (updated != 1) {
            throw BizException.notFoundOrUnauthorized();
        }
        // 检索 SQL 强制 join ACTIVE 文档 + 当前修订，删除后即刻不可搜（分片保留但不可达）
        recordAudit(ownerId, "kb.document.delete", "KB_DOCUMENT", docId, Map.of());
        // 清理该文档的向量
        vectorIndexService.onDocumentDeleted(ownerId, docId, doc.getKbId());
    }

    @Transactional
    public KbDtos.KbDocumentView moveDocument(String ownerId, String docId, String folderId, Long expectedVersion) {
        if (expectedVersion == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "expectedVersion 不能为空");
        }
        KbDocument doc = requireDocument(ownerId, docId);
        String targetFolder = blankToNull(folderId);
        if (targetFolder != null) {
            requireFolder(ownerId, doc.getKbId(), targetFolder);
        }
        int updated = documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getDocId, docId)
                .eq(KbDocument::getVersion, expectedVersion)
                .eq(KbDocument::getStatus, "ACTIVE")
                .set(KbDocument::getFolderId, targetFolder)
                .set(KbDocument::getVersion, expectedVersion + 1)
                .set(KbDocument::getUpdatedAt, utcNow()));
        if (updated != 1) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        doc.setFolderId(targetFolder);
        doc.setVersion(expectedVersion + 1);
        return toView(doc, contentOf(doc));
    }

    /** 同事务写 kb_revision + kb_chunk，并标记 INDEXED */
    private KbRevision createRevision(KbDocument doc, int revisionNo, String content, String sourceType) {
        KbRevision revision = new KbRevision();
        revision.setRevisionId(IdGenerator.nextId("rev_"));
        revision.setOwnerId(doc.getOwnerId());
        revision.setDocId(doc.getDocId());
        revision.setRevisionNo(revisionNo);
        revision.setContentMarkdown(content);
        revision.setContentHash(IdGenerator.sha256Hex(content));
        revision.setSourceType(sourceType);
        revision.setIndexGeneration(1L);
        revision.setIndexStatus("INDEXED");
        revisionMapper.insert(revision);

        List<MarkdownChunker.Chunk> chunks = MarkdownChunker.split(content);
        for (MarkdownChunker.Chunk chunk : chunks) {
            KbChunk row = new KbChunk();
            row.setChunkId(IdGenerator.nextId("chk_"));
            row.setOwnerId(doc.getOwnerId());
            row.setDocId(doc.getDocId());
            row.setRevisionId(revision.getRevisionId());
            row.setChunkIndex(chunk.index());
            row.setHeadingPath(chunk.headingPath());
            row.setCharStart(chunk.charStart());
            row.setCharEnd(chunk.charEnd());
            row.setChunkText(chunk.text());
            chunkMapper.insert(row);
        }
        return revision;
    }

    // ---------------------------------------------------------------- 导入 / 导出

    /**
     * 导入预览 / 提交：通过 {@link DocumentParserRegistry} 统一解析，原生支持 TXT / MD / HTML；
     * DOCX / PDF 明确返回 UNSUPPORTED（不伪解析）。保持既有响应契约不变。
     */
    public KbDtos.ImportResponse importDocument(String ownerId, KbDtos.ImportRequest request) {
        if (request == null || blankToNull(request.kbId()) == null || blankToNull(request.fileId()) == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "kbId 与 fileId 必填");
        }
        requireBase(ownerId, request.kbId());
        String mode = request.mode() == null ? "" : request.mode().toUpperCase(Locale.ROOT);
        if (!"PREVIEW".equals(mode) && !"COMMIT".equals(mode)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "mode 必须是 PREVIEW 或 COMMIT");
        }
        FilePort.FileMetaSnapshot meta = filePort.getActiveFileMeta(ownerId, request.fileId())
                .orElseThrow(BizException::notFoundOrUnauthorized);
        // 格式判定用原始文件名（大小写不敏感），解析前先给出明确的支持范围
        DocumentFormat format = DocumentFormat.fromFileName(meta.displayName());
        if (format == DocumentFormat.UNKNOWN) {
            format = DocumentFormat.fromMimeType(meta.mimeType() != null ? meta.mimeType() : meta.detectedMimeType());
        }
        if (format == DocumentFormat.DOCX || format == DocumentFormat.PDF) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "暂不支持解析 " + format + " 文档（未引入解析库），可先转换为 TXT / MD / HTML 后再导入");
        }
        if (!format.nativelyParsed()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "仅支持导入 TXT / MD / HTML 文件");
        }
        if (meta.sizeBytes() > MAX_IMPORT_BYTES) {
            throw new BizException(ErrorCode.QUOTA_EXCEEDED, "导入文件超过 5MB 上限");
        }

        byte[] bytes;
        try {
            Path path = filePort.resolveAuthorizedFilePath(ownerId, request.fileId());
            bytes = Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "读取导入文件失败");
        }
        String sourceHash = IdGenerator.sha256Hex(bytes);
        DocumentParser.ParseResult parsed = parserRegistry.parse(meta.displayName(), meta.mimeType(), bytes);
        if (!parsed.isOk()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    parsed.message() == null ? "文档解析失败" : parsed.message());
        }
        String text = parsed.markdown();
        String title = blankToNull(request.title()) != null
                ? request.title().trim() : stripExtension(meta.displayName());

        if ("PREVIEW".equals(mode)) {
            return new KbDtos.ImportResponse(text, title, sourceHash, null);
        }
        if (blankToNull(request.sourceHash()) != null
                && !request.sourceHash().equalsIgnoreCase(sourceHash)) {
            throw new BizException(ErrorCode.CONFLICT, "来源文件已变化，请重新预览后再导入");
        }
        KbDtos.KbDocumentView document = createDocument(ownerId, request.kbId(), request.folderId(),
                title, text, "IMPORT", request.fileId());
        return new KbDtos.ImportResponse(text, title, sourceHash, document);
    }

    public KbDtos.ExportResponse exportDocument(String ownerId, String docId) {
        KbDocument doc = requireDocument(ownerId, docId);
        String content = contentOf(doc);
        return new KbDtos.ExportResponse(doc.getTitle(), content, doc.getSourceFileId(),
                doc.getCurrentRevisionId());
    }

    // ---------------------------------------------------------------- 检索

    public KbDtos.SearchResponse search(String ownerId, List<String> kbIds, String query, Integer limit) {
        KeywordResult result = keywordSearchChunks(ownerId, kbIds, query, limit);
        return new KbDtos.SearchResponse(result.indexStatus(), "KEYWORD", toCitationViews(result.chunks()));
    }

    /**
     * 关键词检索内核：返回原始 {@link KbChunk} 列表与索引状态。
     * 供 {@link KbService#search} 与混合检索（{@code HybridKbSearchService}）复用，保持 ngram 行为不变。
     */
    public KeywordResult keywordSearchChunks(String ownerId, List<String> kbIds, String query, Integer limit) {
        String keyword = query == null ? "" : query.trim();
        if (keyword.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "检索关键词不能为空");
        }
        int max = limit == null ? 10 : Math.max(1, Math.min(limit, 50));
        List<String> scope = kbIds == null ? List.of() : kbIds.stream()
                .filter(Objects::nonNull)
                .filter(id -> !id.isBlank())
                .toList();

        String booleanQuery = buildBooleanQuery(keyword);
        String indexStatus = "HEALTHY";
        List<KbChunk> chunks;
        try {
            chunks = chunkMapper.searchFulltext(ownerId, scope, booleanQuery, max);
        } catch (RuntimeException ex) {
            // 全文索引不可用（如 ngram 未建）时降级为 LIKE，并显式标记 DEGRADED
            indexStatus = "DEGRADED";
            chunks = List.of();
        }
        if (chunks.isEmpty()) {
            List<KbChunk> fallback = chunkMapper.searchLike(ownerId, scope, keyword, max);
            if (!fallback.isEmpty()) {
                chunks = fallback;
            }
        }
        return new KeywordResult(indexStatus, chunks);
    }

    /** 关键词检索结果：分片列表 + 索引状态。 */
    public record KeywordResult(String indexStatus, List<KbChunk> chunks) {
    }

    /** 供 KbPort 复用：显式 ownerId + 返回原始实体信息 */
    public List<KbChunk> searchChunksRaw(String ownerId, List<String> kbIds, String query, int limit) {
        KbDtos.SearchResponse response = search(ownerId, kbIds, query, limit);
        if (response.items().isEmpty()) {
            return List.of();
        }
        Map<String, KbChunk> byKey = new HashMap<>();
        for (KbDtos.CitationSnippetView item : response.items()) {
            KbChunk chunk = new KbChunk();
            chunk.setDocId(item.docId());
            chunk.setRevisionId(item.revisionId());
            chunk.setHeadingPath(item.headingPath());
            chunk.setCharStart(item.charStart());
            chunk.setCharEnd(item.charEnd());
            chunk.setChunkText(item.excerpt());
            byKey.put(item.docId() + "|" + item.revisionId() + "|" + item.charStart(), chunk);
        }
        return new ArrayList<>(byKey.values());
    }

    public KbDtos.CitationSnippetView resolveCitation(String ownerId, String docId, String revisionId,
                                                      Integer charStart, Integer charEnd) {
        KbDocument doc = requireDocument(ownerId, docId);
        KbRevision revision = revisionId == null ? null : revisionMapper.selectById(revisionId);
        if (revision == null || !Objects.equals(ownerId, revision.getOwnerId())
                || !Objects.equals(docId, revision.getDocId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        String content = revision.getContentMarkdown() == null ? "" : revision.getContentMarkdown();
        int start = charStart == null ? 0 : Math.max(0, Math.min(charStart, content.length()));
        int end = charEnd == null ? content.length() : Math.max(start, Math.min(charEnd, content.length()));
        String excerpt = content.substring(start, end);
        if (excerpt.length() > 1000) {
            excerpt = excerpt.substring(0, 1000);
        }
        String headingPath = null;
        List<KbChunk> chunks = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getRevisionId, revisionId)
                .orderByAsc(KbChunk::getChunkIndex));
        for (KbChunk chunk : chunks) {
            if (chunk.getCharStart() != null && chunk.getCharEnd() != null
                    && chunk.getCharStart() <= start && chunk.getCharEnd() >= start) {
                headingPath = chunk.getHeadingPath();
                break;
            }
        }
        return new KbDtos.CitationSnippetView(doc.getDocId(), doc.getTitle(), revisionId,
                headingPath, start, end, excerpt);
    }

    private List<KbDtos.CitationSnippetView> toCitationViews(List<KbChunk> chunks) {
        if (chunks.isEmpty()) {
            return List.of();
        }
        List<String> docIds = chunks.stream().map(KbChunk::getDocId).filter(Objects::nonNull).distinct().toList();
        Map<String, String> titleById = new HashMap<>();
        if (!docIds.isEmpty()) {
            for (KbDocument doc : documentMapper.selectBatchIds(docIds)) {
                titleById.put(doc.getDocId(), doc.getTitle());
            }
        }
        List<KbDtos.CitationSnippetView> views = new ArrayList<>();
        for (KbChunk chunk : chunks) {
            String excerpt = chunk.getChunkText() == null ? "" : chunk.getChunkText();
            if (excerpt.length() > 500) {
                excerpt = excerpt.substring(0, 500) + "…";
            }
            views.add(new KbDtos.CitationSnippetView(
                    chunk.getDocId(),
                    titleById.get(chunk.getDocId()),
                    chunk.getRevisionId(),
                    chunk.getHeadingPath(),
                    chunk.getCharStart() == null ? 0 : chunk.getCharStart(),
                    chunk.getCharEnd() == null ? 0 : chunk.getCharEnd(),
                    excerpt
            ));
        }
        return views;
    }

    /**
     * 中文 / 英文关键词 → MySQL BOOLEAN MODE 串。
     *
     * <p><b>为什么不能整句当一个 token：</b>中文没有空格分词，若把
     * 「北斗七星有什么用处？」整句拼成 {@code +北斗七星有什么用处*}，
     * ngram 全文索引永远匹配不到，导致问答检索命中数为 0、引用注入失效。
     *
     * <p><b>现在的策略（多尺度 ngram + 纯 OR 召回）：</b>
     * <ol>
     *   <li>中文长串按 <b>4 字 / 3 字 / 2 字</b> 三种尺度做滑窗切片，覆盖 ngram
     *       （默认 {@code ngram_token_size=2}）切出的各种词组，避免漏掉
     *       「大熊座」这类 3 字词；</li>
     *   <li>所有片段用空格连接（MySQL BOOLEAN MODE 下空格即 OR），命中任意片段即可召回；</li>
     *   <li><b>不加 {@code +}</b>：自然语言提问里必含虚词（「的」「有」「什么」），
     *       强制首个片段必须命中会把本该召回的文档全部过滤掉。
     *       排序仍按相关度 {@code MATCH ... AGAINST} 降序，靠前的就是最相关片段。</li>
     * </ol>
     */
    static String buildBooleanQuery(String query) {
        String cleaned = query.replaceAll("[+\\-><()~*\"@]", " ").trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        List<String> grams = new ArrayList<>();
        for (String rawToken : cleaned.split("\\s+")) {
            String word = rawToken.replaceAll("[\\p{P}\\p{S}]", "").trim();
            if (word.isEmpty()) {
                continue;
            }
            if (containsCjk(word)) {
                grams.addAll(splitCjkMultiScale(word));
            } else {
                grams.add(word);
            }
        }
        // 去重保序，限制片段数量避免布尔串过长
        LinkedHashSet<String> unique = new LinkedHashSet<>(grams);
        List<String> tokens = new ArrayList<>(unique);
        if (tokens.isEmpty()) {
            return "";
        }
        if (tokens.size() > MAX_BOOLEAN_TOKENS) {
            tokens = tokens.subList(0, MAX_BOOLEAN_TOKENS);
        }
        StringBuilder builder = new StringBuilder();
        for (String token : tokens) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(token).append('*');
        }
        return builder.toString();
    }

    /** 是否包含中日韩统一表意文字。 */
    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.UnicodeScript.of(text.charAt(i)) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    /**
     * 中文串多尺度切片：4 字、3 字、2 字窗口各切一遍，去重保序。
     *
     * <p>为什么需要多尺度：ngram 索引按 2 字为一 token，但用户输入的自然语言母串
     * 里真正的「词」长度不定（2~4 字都有），单一切片尺度会漏词。
     * 例如「大熊座在哪」只切 4 字会得到「大熊座在」，永远匹配不到正文里的「大熊座」。</p>
     */
    private static List<String> splitCjkMultiScale(String word) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (int size : new int[]{4, 3, 2}) {
            out.addAll(splitCjk(word, size));
        }
        return new ArrayList<>(out);
    }

    /**
     * 把无空格的中文串按 {@code size} 字滑窗切块，使 ngram 索引能够召回。
     * 字符串短于 {@code size} 时直接返回整串。
     */
    private static List<String> splitCjk(String word, int size) {
        List<String> out = new ArrayList<>();
        int step = Math.max(2, size);
        if (word.length() <= step) {
            out.add(word);
            return out;
        }
        for (int i = 0; i + step <= word.length(); i += 1) {
            out.add(word.substring(i, i + step));
        }
        // 尾部不足一个窗口时补上最后 2 字，避免丢尾部语义
        String tail = word.substring(word.length() - Math.min(2, word.length()));
        out.add(tail);
        return out;
    }

    /** BOOLEAN MODE 串最多保留的片段数（过长会拖慢检索且无收益）。 */
    private static final int MAX_BOOLEAN_TOKENS = 16;

    // ---------------------------------------------------------------- 内部工具

    private KbDtos.KbDocumentView toView(KbDocument doc, String content) {
        return new KbDtos.KbDocumentView(
                doc.getDocId(),
                doc.getKbId(),
                doc.getFolderId(),
                doc.getTitle(),
                doc.getCurrentRevisionId(),
                doc.getVersion(),
                doc.getStatus(),
                doc.getSourceFileId(),
                content
        );
    }

    private String requireTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "文档标题不能为空");
        }
        String normalized = title.trim();
        if (normalized.length() > 255) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "文档标题不能超过 255 字符");
        }
        return normalized;
    }

    private String normalizeSourceType(String sourceType) {
        if (sourceType == null) {
            return "MANUAL";
        }
        String upper = sourceType.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "MANUAL", "IMPORT", "AGENT" -> upper;
            default -> "MANUAL";
        };
    }

    private String stripExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "未命名文档";
        }
        String name = fileName.replace("\\", "/");
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.isBlank() ? "未命名文档" : name;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private void recordAudit(String ownerId, String action, String targetType, String targetId,
                             Map<String, Object> meta) {
        try {
            auditPort.recordEvent(new AuditPort.AuditCommand(
                    ownerId, "USER", ownerId, "kb", action, targetType, targetId,
                    "ALLOW", null, meta, null, null));
        } catch (RuntimeException ignored) {
            // 审计失败不阻断主流程
        }
    }

    /** 供测试与排序使用 */
    static Comparator<KbChunk> byChunkIndex() {
        return Comparator.comparing(c -> c.getChunkIndex() == null ? 0 : c.getChunkIndex());
    }
}
