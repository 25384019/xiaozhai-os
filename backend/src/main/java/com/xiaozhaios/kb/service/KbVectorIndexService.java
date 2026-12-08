package com.xiaozhaios.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.kb.config.KbVectorProperties;
import com.xiaozhaios.kb.entity.KbChunk;
import com.xiaozhaios.kb.entity.KbDocument;
import com.xiaozhaios.kb.entity.KbRevision;
import com.xiaozhaios.kb.entity.KbVectorIndex;
import com.xiaozhaios.kb.mapper.KbChunkMapper;
import com.xiaozhaios.kb.mapper.KbDocumentMapper;
import com.xiaozhaios.kb.mapper.KbRevisionMapper;
import com.xiaozhaios.kb.mapper.KbVectorIndexMapper;
import com.xiaozhaios.kb.vector.EmbeddingClient;
import com.xiaozhaios.kb.vector.EmbeddingException;
import com.xiaozhaios.kb.vector.QdrantClient;
import com.xiaozhaios.kb.vector.QdrantUnavailableException;
import com.xiaozhaios.kb.vector.VectorSearchService;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 向量索引服务：切片 → Embedding → Qdrant 写入，并维护 {@code kb_vector_index} 状态。
 *
 * <p>核心不变量：
 * <ul>
 *   <li><b>可选</b>：未启用或 Qdrant 不可用时，全部方法安全返回 / 记录状态，不阻断 MySQL 主流程；</li>
 *   <li><b>增量</b>：写新修订前先按 docId 清理旧向量，确保同一文档只保留当前修订的向量；</li>
 *   <li><b>可核对</b>：状态表记录 modelVersion / dimension / pointCount / retryCount / lastError，供一致性核对；</li>
 *   <li><b>可重试</b>：embedding 可重试异常按 {@code maxRetry} 指数退避重试，超限记 FAILED。</li>
 * </ul>
 */
@Service
public class KbVectorIndexService {

    private static final Logger log = LoggerFactory.getLogger(KbVectorIndexService.class);

    static final String STATE_PENDING = "PENDING";
    static final String STATE_INDEXED = "INDEXED";
    static final String STATE_FAILED = "FAILED";
    static final String STATE_SKIPPED = "SKIPPED";
    static final String STATE_DELETED = "DELETED";

    private final KbVectorProperties properties;
    private final QdrantClient qdrantClient;
    private final EmbeddingClient embeddingClient;
    private final VectorSearchService vectorSearchService;
    private final KbChunkMapper chunkMapper;
    private final KbRevisionMapper revisionMapper;
    private final KbDocumentMapper documentMapper;
    private final KbVectorIndexMapper vectorIndexMapper;

    public KbVectorIndexService(KbVectorProperties properties,
                                QdrantClient qdrantClient,
                                EmbeddingClient embeddingClient,
                                VectorSearchService vectorSearchService,
                                KbChunkMapper chunkMapper,
                                KbRevisionMapper revisionMapper,
                                KbDocumentMapper documentMapper,
                                KbVectorIndexMapper vectorIndexMapper) {
        this.properties = properties;
        this.qdrantClient = qdrantClient;
        this.embeddingClient = embeddingClient;
        this.vectorSearchService = vectorSearchService;
        this.chunkMapper = chunkMapper;
        this.revisionMapper = revisionMapper;
        this.documentMapper = documentMapper;
        this.vectorIndexMapper = vectorIndexMapper;
    }

    /** 是否启用了向量索引。 */
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /**
     * 为某个修订建立索引（异步或同步调用均可）。失败不抛出到主流程，只记录状态。
     */
    public void indexRevision(KbDocument doc, KbRevision revision) {
        if (!properties.isEnabled() || doc == null || revision == null) {
            return;
        }
        upsertState(doc.getOwnerId(), doc.getKbId(), doc.getDocId(), revision.getRevisionId(),
                revision.getRevisionNo(), STATE_PENDING, embeddingClient.modelVersion(), 0, 0, null);
        try {
            List<KbChunk> chunks = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                    .eq(KbChunk::getRevisionId, revision.getRevisionId())
                    .orderByAsc(KbChunk::getChunkIndex));
            if (chunks.isEmpty()) {
                // 空文档无分片，标记 SKIPPED（语义检索无内容）
                upsertState(doc.getOwnerId(), doc.getKbId(), doc.getDocId(), revision.getRevisionId(),
                        revision.getRevisionNo(), STATE_SKIPPED, embeddingClient.modelVersion(), 0, 0, null);
                return;
            }
            // 增量更新：先清理该文档旧向量，避免历史修订残留
            try {
                qdrantClient.deleteByDoc(doc.getOwnerId(), doc.getDocId());
            } catch (QdrantUnavailableException ignored) {
                // 首次建库 collection 不存在时忽略，后续 ensureCollection 会创建
            }
            int dim = embeddingClient.dimension();
            qdrantClient.ensureCollection(Math.max(dim, 1));

            List<QdrantClient.Point> points = new ArrayList<>();
            int batch = Math.max(1, properties.getUpsertBatchSize());
            for (KbChunk chunk : chunks) {
                float[] vector = embedWithRetry(chunk.getChunkText());
                if (vector.length == 0) {
                    continue;
                }
                if (dim <= 0) {
                    dim = vector.length;
                    qdrantClient.ensureCollection(dim);
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("ownerId", doc.getOwnerId());
                payload.put("kbId", doc.getKbId());
                payload.put("docId", doc.getDocId());
                payload.put("revisionId", revision.getRevisionId());
                payload.put("revisionNo", revision.getRevisionNo());
                payload.put("chunkId", chunk.getChunkId());
                payload.put("chunkIndex", chunk.getChunkIndex());
                payload.put("headingPath", chunk.getHeadingPath());
                payload.put("charStart", chunk.getCharStart());
                payload.put("charEnd", chunk.getCharEnd());
                payload.put("modelVersion", embeddingClient.modelVersion());
                String text = chunk.getChunkText() == null ? "" : chunk.getChunkText();
                payload.put("chunkText", text.length() > 1000 ? text.substring(0, 1000) : text);
                points.add(new QdrantClient.Point(pointIdOf(chunk.getChunkId()), vector, payload));
                if (points.size() >= batch) {
                    qdrantClient.upsert(points);
                    points.clear();
                }
            }
            if (!points.isEmpty()) {
                qdrantClient.upsert(points);
            }
            upsertState(doc.getOwnerId(), doc.getKbId(), doc.getDocId(), revision.getRevisionId(),
                    revision.getRevisionNo(), STATE_INDEXED, embeddingClient.modelVersion(),
                    dim, chunks.size(), null);
            vectorSearchService.invalidateHealthCache();
        } catch (RuntimeException ex) {
            log.warn("向量索引失败 docId={} revisionId={}: {}", doc.getDocId(), revision.getRevisionId(),
                    ex.getMessage());
            upsertState(doc.getOwnerId(), doc.getKbId(), doc.getDocId(), revision.getRevisionId(),
                    revision.getRevisionNo(), STATE_FAILED, embeddingClient.modelVersion(), 0, 0,
                    truncate(ex.getMessage()));
        }
    }

    /** 文档删除时清理向量。 */
    public void onDocumentDeleted(String ownerId, String docId, String kbId) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            qdrantClient.deleteByDoc(ownerId, docId);
            vectorIndexMapper.update(null, Wrappers.<KbVectorIndex>lambdaUpdate()
                    .eq(KbVectorIndex::getOwnerId, ownerId)
                    .eq(KbVectorIndex::getDocId, docId)
                    .set(KbVectorIndex::getVectorState, STATE_DELETED)
                    .set(KbVectorIndex::getUpdatedAt, utcNow()));
        } catch (RuntimeException ex) {
            log.warn("清理文档向量失败 docId={}: {}", docId, ex.getMessage());
        }
    }

    /** 索引状态统计（供索引状态查询 API）。 */
    public KbDtosHolder.IndexStatus status(String ownerId, String kbId) {
        List<KbVectorIndex> rows = vectorIndexMapper.selectList(Wrappers.<KbVectorIndex>lambdaQuery()
                .eq(KbVectorIndex::getOwnerId, ownerId)
                .eq(kbId != null && !kbId.isBlank(), KbVectorIndex::getKbId, kbId));
        Map<String, Integer> byState = new LinkedHashMap<>();
        int indexed = 0;
        int failed = 0;
        int pending = 0;
        int skipped = 0;
        String modelVersion = embeddingClient.modelVersion();
        for (KbVectorIndex row : rows) {
            String state = row.getVectorState() == null ? "UNKNOWN" : row.getVectorState();
            byState.merge(state, 1, Integer::sum);
            switch (state) {
                case STATE_INDEXED -> indexed++;
                case STATE_FAILED -> failed++;
                case STATE_PENDING -> pending++;
                case STATE_SKIPPED -> skipped++;
                default -> {
                }
            }
        }
        boolean available = vectorSearchService.isAvailable();
        return new KbDtosHolder.IndexStatus(properties.isEnabled(), available, modelVersion,
                rows.size(), indexed, failed, pending, skipped, byState);
    }

    /**
     * 一致性核对：比对 ACTIVE 文档的当前修订与向量索引状态，列出缺失/过期项。
     */
    public KbDtosHolder.ConsistencyReport consistencyCheck(String ownerId, String kbId) {
        List<KbDocument> docs = documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                .eq(KbDocument::getOwnerId, ownerId)
                .eq(kbId != null && !kbId.isBlank(), KbDocument::getKbId, kbId)
                .eq(KbDocument::getStatus, "ACTIVE"));
        List<KbVectorIndex> rows = vectorIndexMapper.selectList(Wrappers.<KbVectorIndex>lambdaQuery()
                .eq(KbVectorIndex::getOwnerId, ownerId));
        Map<String, KbVectorIndex> byRev = new HashMap<>();
        for (KbVectorIndex row : rows) {
            if (row.getRevisionId() != null) {
                byRev.put(row.getRevisionId(), row);
            }
        }
        List<String> missing = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        int consistent = 0;
        for (KbDocument doc : docs) {
            String revId = doc.getCurrentRevisionId();
            if (revId == null) {
                continue;
            }
            KbVectorIndex row = byRev.get(revId);
            if (row == null || STATE_PENDING.equals(row.getVectorState()) || STATE_FAILED.equals(row.getVectorState())) {
                missing.add(doc.getDocId());
            } else if (STATE_DELETED.equals(row.getVectorState()) || STATE_SKIPPED.equals(row.getVectorState())) {
                stale.add(doc.getDocId());
            } else if (STATE_INDEXED.equals(row.getVectorState())
                    && !Objects.equals(row.getModelVersion(), embeddingClient.modelVersion())) {
                stale.add(doc.getDocId());
            } else {
                consistent++;
            }
        }
        return new KbDtosHolder.ConsistencyReport(docs.size(), consistent, missing, stale);
    }

    /**
     * 全量重建：清空 collection 后，对指定范围内所有 ACTIVE 文档当前修订重新索引。
     */
    public KbDtosHolder.RebuildResult rebuild(String ownerId, List<String> kbIds) {
        if (!properties.isEnabled()) {
            return new KbDtosHolder.RebuildResult(false, 0, 0, 0, "向量检索未启用");
        }
        List<KbDocument> docs = documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                .eq(KbDocument::getOwnerId, ownerId)
                .in(kbIds != null && !kbIds.isEmpty(), KbDocument::getKbId, kbIds)
                .eq(KbDocument::getStatus, "ACTIVE"));
        int ok = 0;
        int fail = 0;
        for (KbDocument doc : docs) {
            if (doc.getCurrentRevisionId() == null) {
                continue;
            }
            KbRevision revision = revisionMapper.selectById(doc.getCurrentRevisionId());
            if (revision == null) {
                fail++;
                continue;
            }
            indexRevision(doc, revision);
            KbVectorIndex row = vectorIndexMapper.selectOne(Wrappers.<KbVectorIndex>lambdaQuery()
                    .eq(KbVectorIndex::getRevisionId, revision.getRevisionId()));
            if (row != null && STATE_INDEXED.equals(row.getVectorState())) {
                ok++;
            } else {
                fail++;
            }
        }
        return new KbDtosHolder.RebuildResult(true, docs.size(), ok, fail,
                fail == 0 ? null : "部分文档索引失败，详见索引状态");
    }

    /**
     * 重试所有 FAILED 状态且未超上限的索引（后台任务调用）。
     */
    public int retryFailed(int maxRetry) {
        if (!properties.isEnabled()) {
            return 0;
        }
        List<KbVectorIndex> failedRows = vectorIndexMapper.selectList(Wrappers.<KbVectorIndex>lambdaQuery()
                .eq(KbVectorIndex::getVectorState, STATE_FAILED));
        int retried = 0;
        for (KbVectorIndex row : failedRows) {
            int attempts = row.getRetryCount() == null ? 0 : row.getRetryCount();
            if (attempts >= maxRetry) {
                continue;
            }
            KbRevision revision = row.getRevisionId() == null ? null : revisionMapper.selectById(row.getRevisionId());
            KbDocument doc = row.getDocId() == null ? null : documentMapper.selectById(row.getDocId());
            if (revision == null || doc == null || !"ACTIVE".equals(doc.getStatus())) {
                continue;
            }
            row.setRetryCount(attempts + 1);
            vectorIndexMapper.updateById(row);
            indexRevision(doc, revision);
            retried++;
        }
        return retried;
    }

    // ------------------------------------------------------------------ 内部

    private float[] embedWithRetry(String text) {
        int maxRetry = Math.max(1, properties.getMaxRetry());
        EmbeddingException last = null;
        for (int attempt = 1; attempt <= maxRetry; attempt++) {
            try {
                return embeddingClient.embed(text);
            } catch (EmbeddingException ex) {
                last = ex;
                if (!ex.isRetryable()) {
                    break;
                }
                try {
                    Thread.sleep(Math.min(2000L, 200L * attempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw last == null ? new EmbeddingException("Embedding 失败", false) : last;
    }

    private void upsertState(String ownerId, String kbId, String docId, String revisionId,
                             Integer revisionNo, String state, String modelVersion,
                             int dimension, int pointCount, String error) {
        try {
            KbVectorIndex existing = vectorIndexMapper.selectOne(Wrappers.<KbVectorIndex>lambdaQuery()
                    .eq(KbVectorIndex::getRevisionId, revisionId));
            if (existing == null) {
                KbVectorIndex row = new KbVectorIndex();
                row.setIndexId(IdGenerator.nextId("vix_"));
                row.setOwnerId(ownerId);
                row.setKbId(kbId);
                row.setDocId(docId);
                row.setRevisionId(revisionId);
                row.setRevisionNo(revisionNo);
                row.setVectorState(state);
                row.setModelVersion(modelVersion);
                row.setDimension(dimension);
                row.setPointCount(pointCount);
                row.setRetryCount(0);
                row.setLastError(error);
                row.setCreatedAt(utcNow());
                row.setUpdatedAt(utcNow());
                vectorIndexMapper.insert(row);
            } else {
                existing.setVectorState(state);
                existing.setModelVersion(modelVersion);
                existing.setDimension(dimension);
                existing.setPointCount(pointCount);
                existing.setLastError(error);
                existing.setUpdatedAt(utcNow());
                vectorIndexMapper.updateById(existing);
            }
        } catch (RuntimeException ex) {
            log.warn("写入索引状态失败 revisionId={}: {}", revisionId, ex.getMessage());
        }
    }

    /** 由 chunkId 生成稳定的 Qdrant point id（UUID 形式，供 Qdrant 接受）。 */
    static String pointIdOf(String chunkId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((chunkId == null ? "nil" : chunkId).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                sb.append(String.format("%02x", digest[i]));
                if (i == 3 || i == 5 || i == 7 || i == 9) {
                    sb.append('-');
                }
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 500 ? s.substring(0, 500) : s;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /**
     * 轻量 DTO 容器，避免污染 KbDtos（保持既有 API 契约稳定）。
     */
    public static final class KbDtosHolder {

        private KbDtosHolder() {
        }

        public record IndexStatus(boolean enabled, boolean qdrantAvailable, String modelVersion,
                                  int totalRevisions, int indexed, int failed, int pending, int skipped,
                                  Map<String, Integer> byState) {
        }

        public record ConsistencyReport(int activeDocuments, int consistent, List<String> missing,
                                        List<String> stale) {
        }

        public record RebuildResult(boolean enabled, int totalDocuments, int indexed, int failed, String message) {
        }
    }
}
