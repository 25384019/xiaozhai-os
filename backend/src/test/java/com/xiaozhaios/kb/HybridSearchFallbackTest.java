package com.xiaozhaios.kb;

import com.xiaozhaios.kb.config.KbVectorProperties;
import com.xiaozhaios.kb.dto.KbDtos;
import com.xiaozhaios.kb.entity.KbChunk;
import com.xiaozhaios.kb.entity.KbDocument;
import com.xiaozhaios.kb.mapper.KbChunkMapper;
import com.xiaozhaios.kb.mapper.KbDocumentMapper;
import com.xiaozhaios.kb.service.HybridKbSearchService;
import com.xiaozhaios.kb.service.KbService;
import com.xiaozhaios.kb.vector.EmbeddingClient;
import com.xiaozhaios.kb.vector.QdrantClient;
import com.xiaozhaios.kb.vector.QdrantUnavailableException;
import com.xiaozhaios.kb.vector.VectorRetriever;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 混合检索降级与权限过滤单测。
 *
 * <p>验证三条硬约束：
 * <ol>
 *   <li>Qdrant 不可用 / 未启用 → 自动降级为关键词，mode=KEYWORD_FALLBACK，绝不伪装向量；</li>
 *   <li>向量命中必须在服务端复核 owner / ACTIVE / 当前修订，越权命中被丢弃；</li>
 *   <li>每条结果带真实 docId 与 revisionId（内容版本）。</li>
 * </ol>
 */
class HybridSearchFallbackTest {

    private KbService kbService;
    private VectorRetriever vectorRetriever;
    private KbVectorProperties properties;
    private EmbeddingClient embeddingClient;
    private KbChunkMapper chunkMapper;
    private KbDocumentMapper documentMapper;
    private HybridKbSearchService service;

    @BeforeEach
    void setUp() {
        kbService = mock(KbService.class);
        vectorRetriever = mock(VectorRetriever.class);
        properties = new KbVectorProperties();
        embeddingClient = mock(EmbeddingClient.class);
        chunkMapper = mock(KbChunkMapper.class);
        documentMapper = mock(KbDocumentMapper.class);
        service = new HybridKbSearchService(kbService, vectorRetriever, properties,
                embeddingClient, chunkMapper, documentMapper);
        when(embeddingClient.modelVersion()).thenReturn("text-embedding-3-small");
    }

    private KbChunk chunk(String chunkId, String docId, String revisionId, int index, String text) {
        KbChunk c = new KbChunk();
        c.setChunkId(chunkId);
        c.setOwnerId("u1");
        c.setDocId(docId);
        c.setRevisionId(revisionId);
        c.setChunkIndex(index);
        c.setCharStart(0);
        c.setCharEnd(text.length());
        c.setChunkText(text);
        return c;
    }

    private KbDocument doc(String docId, String ownerId, String revisionId, String status) {
        KbDocument d = new KbDocument();
        d.setDocId(docId);
        d.setOwnerId(ownerId);
        d.setCurrentRevisionId(revisionId);
        d.setStatus(status);
        d.setTitle("标题-" + docId);
        return d;
    }

    @Test
    void keywordModeWhenNotRequestedHybrid() {
        when(kbService.keywordSearchChunks(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new KbService.KeywordResult("HEALTHY",
                        List.of(chunk("chk_1", "doc_1", "rev_1", 0, "关键词命中内容"))));
        when(documentMapper.selectBatchIds(any())).thenReturn(List.of(doc("doc_1", "u1", "rev_1", "ACTIVE")));

        KbDtos.HybridSearchResponse resp = service.search("u1", List.of("kb1"), "关键词", 10, null);

        assertEquals(KbDtos.SearchMode.KEYWORD, resp.mode());
        assertEquals(1, resp.items().size());
        assertEquals("doc_1", resp.items().get(0).docId());
        assertEquals("rev_1", resp.items().get(0).revisionId());
    }

    @Test
    void fallbackWhenVectorDisabled() {
        properties.setEnabled(false);
        when(kbService.keywordSearchChunks(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new KbService.KeywordResult("HEALTHY",
                        List.of(chunk("chk_1", "doc_1", "rev_1", 0, "关键词命中"))));
        when(documentMapper.selectBatchIds(any())).thenReturn(List.of(doc("doc_1", "u1", "rev_1", "ACTIVE")));

        KbDtos.HybridSearchResponse resp = service.search("u1", List.of("kb1"), "关键词", 10, "HYBRID");

        assertEquals(KbDtos.SearchMode.KEYWORD_FALLBACK, resp.mode());
        assertEquals(1, resp.items().size());
    }

    @Test
    void fallbackWhenQdrantUnavailable() {
        properties.setEnabled(true);
        when(vectorRetriever.isAvailable()).thenReturn(false);
        when(kbService.keywordSearchChunks(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new KbService.KeywordResult("HEALTHY",
                        List.of(chunk("chk_1", "doc_1", "rev_1", 0, "关键词命中"))));
        when(documentMapper.selectBatchIds(any())).thenReturn(List.of(doc("doc_1", "u1", "rev_1", "ACTIVE")));

        KbDtos.HybridSearchResponse resp = service.search("u1", List.of("kb1"), "关键词", 10, "HYBRID");

        assertEquals(KbDtos.SearchMode.KEYWORD_FALLBACK, resp.mode());
    }

    @Test
    void fallbackWhenVectorSearchThrows() {
        properties.setEnabled(true);
        when(vectorRetriever.isAvailable()).thenReturn(true);
        when(vectorRetriever.search(anyString(), any(), anyString(), anyInt()))
                .thenThrow(new QdrantUnavailableException("connect refused"));
        when(kbService.keywordSearchChunks(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new KbService.KeywordResult("HEALTHY",
                        List.of(chunk("chk_1", "doc_1", "rev_1", 0, "关键词命中"))));
        when(documentMapper.selectBatchIds(any())).thenReturn(List.of(doc("doc_1", "u1", "rev_1", "ACTIVE")));

        KbDtos.HybridSearchResponse resp = service.search("u1", List.of("kb1"), "关键词", 10, "HYBRID");

        assertEquals(KbDtos.SearchMode.KEYWORD_FALLBACK, resp.mode());
    }

    @Test
    void hybridDropsUnauthorizedAndStaleVectorHits() {
        properties.setEnabled(true);
        when(vectorRetriever.isAvailable()).thenReturn(true);
        // 关键词无命中
        when(kbService.keywordSearchChunks(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new KbService.KeywordResult("HEALTHY", List.of()));

        // 三条向量命中：own(合法) / 越权(owner=u2) / 过期修订
        QdrantClient.Hit own = new QdrantClient.Hit("p1", 0.9, Map.of("chunkId", "chk_own"));
        QdrantClient.Hit other = new QdrantClient.Hit("p2", 0.8, Map.of("chunkId", "chk_other"));
        QdrantClient.Hit stale = new QdrantClient.Hit("p3", 0.7, Map.of("chunkId", "chk_stale"));
        when(vectorRetriever.search(anyString(), any(), anyString(), anyInt()))
                .thenReturn(List.of(own, other, stale));

        when(chunkMapper.selectBatchIds(any())).thenReturn(List.of(
                chunk("chk_own", "doc_own", "rev_own", 0, "自己的内容"),
                chunk("chk_other", "doc_other", "rev_other", 0, "别人的内容"),
                chunk("chk_stale", "doc_stale", "rev_stale", 0, "过期内容")
        ));
        when(documentMapper.selectBatchIds(any())).thenReturn(List.of(
                doc("doc_own", "u1", "rev_own", "ACTIVE"),
                doc("doc_other", "u2", "rev_other", "ACTIVE"),     // 越权
                doc("doc_stale", "u1", "rev_newer", "ACTIVE")      // 当前修订已变，索引过期
        ));

        KbDtos.HybridSearchResponse resp = service.search("u1", List.of("kb1"), "查询", 10, "HYBRID");

        assertEquals(KbDtos.SearchMode.HYBRID, resp.mode());
        assertEquals(1, resp.items().size(), "越权与过期命中必须被丢弃");
        assertEquals("doc_own", resp.items().get(0).docId());
        assertEquals("rev_own", resp.items().get(0).revisionId());
        assertTrue(resp.items().get(0).channels().contains("VECTOR"));
    }

    @Test
    void emptyQueryRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(
                com.xiaozhaios.kernel.exception.BizException.class,
                () -> service.search("u1", List.of("kb1"), "   ", 10, "HYBRID"));
    }
}
