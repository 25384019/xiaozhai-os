package com.xiaozhaios.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.kb.config.KbVectorProperties;
import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kb.entity.KbChunk;
import com.xiaozhaios.kb.entity.KbDocument;
import com.xiaozhaios.kb.mapper.KbChunkMapper;
import com.xiaozhaios.kb.mapper.KbDocumentMapper;
import com.xiaozhaios.kb.vector.EmbeddingException;
import com.xiaozhaios.kb.vector.QdrantClient;
import com.xiaozhaios.kb.vector.QdrantUnavailableException;
import com.xiaozhaios.kb.vector.RrfFusion;
import com.xiaozhaios.kb.vector.VectorRetriever;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 混合检索服务：MySQL ngram 关键词检索 + Qdrant 向量检索，RRF 融合。
 *
 * <p>关键安全/正确性约束：
 * <ul>
 *   <li>关键词检索始终执行，向量检索为可选增强；</li>
 *   <li>Qdrant / Embedding 不可用时<b>自动降级</b>为关键词，响应 {@code mode=KEYWORD_FALLBACK}，
 *       绝不伪装成向量检索；</li>
 *   <li>向量命中的每一条都在服务端<b>重新校验归属与修订新鲜度</b>（docId 属主、文档 ACTIVE、
 *       当前修订一致），并以 DB 中的真实分片正文为准，不信任 Qdrant payload；</li>
 *   <li>每条结果带来源文档 docId、内容版本 revisionId 与命中通道。</li>
 * </ul>
 */
@Service
public class HybridKbSearchService {

    private static final Logger log = LoggerFactory.getLogger(HybridKbSearchService.class);

    private final KbService kbService;
    private final VectorRetriever vectorRetriever;
    private final KbVectorProperties properties;
    private final com.xiaozhaios.kb.vector.EmbeddingClient embeddingClient;
    private final KbChunkMapper chunkMapper;
    private final KbDocumentMapper documentMapper;

    public HybridKbSearchService(KbService kbService,
                                 VectorRetriever vectorRetriever,
                                 KbVectorProperties properties,
                                 com.xiaozhaios.kb.vector.EmbeddingClient embeddingClient,
                                 KbChunkMapper chunkMapper,
                                 KbDocumentMapper documentMapper) {
        this.kbService = kbService;
        this.vectorRetriever = vectorRetriever;
        this.properties = properties;
        this.embeddingClient = embeddingClient;
        this.chunkMapper = chunkMapper;
        this.documentMapper = documentMapper;
    }

    /**
     * 执行检索。
     *
     * @param requestedMode "HYBRID" 时尝试向量融合，其它值（含 null）走纯关键词
     */
    public KbDtos.HybridSearchResponse search(String ownerId, List<String> kbIds, String query,
                                              Integer limit, String requestedMode) {
        String keyword = query == null ? "" : query.trim();
        if (keyword.isEmpty()) {
            throw new com.xiaozhaios.kernel.exception.BizException(
                    com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "检索关键词不能为空");
        }
        int max = limit == null ? 10 : Math.max(1, Math.min(limit, 50));
        List<String> scope = kbIds == null ? List.of() : kbIds.stream()
                .filter(Objects::nonNull).filter(id -> !id.isBlank()).toList();

        KbService.KeywordResult kw = kbService.keywordSearchChunks(ownerId, scope, keyword, max);
        List<KbChunk> keywordChunks = kw.chunks();
        String indexStatus = kw.indexStatus();

        boolean wantHybrid = "HYBRID".equalsIgnoreCase(requestedMode == null ? "" : requestedMode.trim());
        KbDtos.SearchMode mode = KbDtos.SearchMode.KEYWORD;
        List<KbChunk> vectorChunks = List.of();

        if (wantHybrid) {
            if (!properties.isEnabled()) {
                mode = KbDtos.SearchMode.KEYWORD_FALLBACK;
            } else if (!vectorRetriever.isAvailable()) {
                mode = KbDtos.SearchMode.KEYWORD_FALLBACK;
            } else {
                try {
                    List<QdrantClient.Hit> hits = vectorRetriever.search(ownerId, scope, keyword, max * 2);
                    vectorChunks = loadVerifiedChunks(ownerId, hits);
                    mode = KbDtos.SearchMode.HYBRID;
                } catch (QdrantUnavailableException | EmbeddingException ex) {
                    log.info("向量检索不可用，降级为关键词检索: {}", ex.getMessage());
                    mode = KbDtos.SearchMode.KEYWORD_FALLBACK;
                } catch (RuntimeException ex) {
                    log.warn("向量检索异常，降级为关键词检索: {}", ex.getMessage());
                    mode = KbDtos.SearchMode.KEYWORD_FALLBACK;
                }
            }
        }

        List<KbDtos.HybridHitView> items;
        if (mode == KbDtos.SearchMode.HYBRID) {
            items = fuseAndBuild(ownerId, keywordChunks, vectorChunks, max);
        } else {
            items = buildFromChunks(ownerId, keywordChunks, max, "KEYWORD");
        }
        String modelVersion = properties.isEnabled() ? embeddingClient.modelVersion() : null;
        return new KbDtos.HybridSearchResponse(mode, indexStatus, modelVersion, items);
    }

    // ------------------------------------------------------------------ 内部

    private List<KbDtos.HybridHitView> fuseAndBuild(String ownerId, List<KbChunk> keywordChunks,
                                                    List<KbChunk> vectorChunks, int limit) {
        Map<String, List<String>> channels = new LinkedHashMap<>();
        channels.put("KEYWORD", keysOf(keywordChunks));
        channels.put("VECTOR", keysOf(vectorChunks));

        Map<String, KbChunk> byKey = new LinkedHashMap<>();
        for (KbChunk c : keywordChunks) {
            byKey.putIfAbsent(keyOf(c), c);
        }
        for (KbChunk c : vectorChunks) {
            byKey.putIfAbsent(keyOf(c), c);
        }

        List<RrfFusion.Fused> fused = RrfFusion.fuse(channels);
        Map<String, String> titleById = titlesFor(ownerId, byKey.values());
        List<KbDtos.HybridHitView> out = new ArrayList<>();
        for (RrfFusion.Fused f : fused) {
            KbChunk chunk = byKey.get(f.key());
            if (chunk == null) {
                continue;
            }
            out.add(toView(chunk, titleById.get(chunk.getDocId()), f.channels(), f.score()));
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    private List<KbDtos.HybridHitView> buildFromChunks(String ownerId, List<KbChunk> chunks, int limit, String channel) {
        List<KbDtos.HybridHitView> out = new ArrayList<>();
        Map<String, String> titleById = titlesFor(ownerId, chunks);
        int rank = 0;
        for (KbChunk chunk : chunks) {
            if (out.size() >= limit) {
                break;
            }
            rank++;
            out.add(toView(chunk, titleById.get(chunk.getDocId()), List.of(channel), 1.0 / (60 + rank)));
        }
        return out;
    }

    /**
     * 加载并复核向量命中：docId 属主一致、文档 ACTIVE、当前修订一致，正文以 DB 为准。
     */
    private List<KbChunk> loadVerifiedChunks(String ownerId, List<QdrantClient.Hit> hits) {
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> chunkIds = new LinkedHashSet<>();
        for (QdrantClient.Hit hit : hits) {
            Object chunkId = hit.payload() == null ? null : hit.payload().get("chunkId");
            if (chunkId != null) {
                chunkIds.add(String.valueOf(chunkId));
            }
        }
        if (chunkIds.isEmpty()) {
            return List.of();
        }
        List<KbChunk> loaded = chunkMapper.selectBatchIds(chunkIds);
        Map<String, KbChunk> byId = new HashMap<>();
        for (KbChunk c : loaded) {
            byId.put(c.getChunkId(), c);
        }
        // 批量加载文档用于权限与版本校验
        List<String> docIds = loaded.stream().map(KbChunk::getDocId).filter(Objects::nonNull).distinct().toList();
        Map<String, KbDocument> docById = new HashMap<>();
        if (!docIds.isEmpty()) {
            for (KbDocument doc : documentMapper.selectBatchIds(docIds)) {
                docById.put(doc.getDocId(), doc);
            }
        }
        List<KbChunk> verified = new ArrayList<>();
        for (QdrantClient.Hit hit : hits) {
            Object chunkId = hit.payload() == null ? null : hit.payload().get("chunkId");
            if (chunkId == null) {
                continue;
            }
            KbChunk chunk = byId.get(String.valueOf(chunkId));
            if (chunk == null) {
                continue; // 分片已不存在（被清理），丢弃
            }
            KbDocument doc = docById.get(chunk.getDocId());
            if (doc == null
                    || !Objects.equals(ownerId, doc.getOwnerId())
                    || !"ACTIVE".equals(doc.getStatus())
                    || !Objects.equals(doc.getCurrentRevisionId(), chunk.getRevisionId())) {
                continue; // 权限不符或修订已过期，丢弃
            }
            verified.add(chunk);
        }
        return verified;
    }

    private Map<String, String> titlesFor(String ownerId, Iterable<KbChunk> chunks) {
        LinkedHashSet<String> docIds = new LinkedHashSet<>();
        for (KbChunk c : chunks) {
            if (c.getDocId() != null) {
                docIds.add(c.getDocId());
            }
        }
        Map<String, String> titles = new HashMap<>();
        if (docIds.isEmpty()) {
            return titles;
        }
        for (KbDocument doc : documentMapper.selectBatchIds(docIds)) {
            if (Objects.equals(ownerId, doc.getOwnerId())) {
                titles.put(doc.getDocId(), doc.getTitle());
            }
        }
        return titles;
    }

    private KbDtos.HybridHitView toView(KbChunk chunk, String title, List<String> channels, double score) {
        String excerpt = chunk.getChunkText() == null ? "" : chunk.getChunkText();
        if (excerpt.length() > 500) {
            excerpt = excerpt.substring(0, 500) + "…";
        }
        return new KbDtos.HybridHitView(
                chunk.getDocId(),
                title,
                chunk.getRevisionId(),
                chunk.getHeadingPath(),
                chunk.getCharStart() == null ? 0 : chunk.getCharStart(),
                chunk.getCharEnd() == null ? 0 : chunk.getCharEnd(),
                excerpt,
                channels,
                score
        );
    }

    private static String keyOf(KbChunk c) {
        return c.getDocId() + "|" + c.getRevisionId() + "|" + c.getChunkIndex();
    }

    private static List<String> keysOf(List<KbChunk> chunks) {
        List<String> keys = new ArrayList<>();
        for (KbChunk c : chunks) {
            keys.add(keyOf(c));
        }
        return keys;
    }
}
