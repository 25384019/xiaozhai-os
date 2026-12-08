package com.xiaozhaios.kb.vector;

import com.xiaozhaios.kb.config.KbVectorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 向量召回实现：Embedding 查询向量 → Qdrant 过滤检索，并带健康检查缓存。
 */
@Component
public class VectorSearchService implements VectorRetriever {

    private static final Logger log = LoggerFactory.getLogger(VectorSearchService.class);
    private static final long HEALTH_CACHE_MS = 5000L;

    private final QdrantClient qdrantClient;
    private final EmbeddingClient embeddingClient;
    private final KbVectorProperties properties;

    private volatile long lastHealthCheckAt = 0L;
    private volatile boolean lastHealth = false;

    public VectorSearchService(QdrantClient qdrantClient,
                               EmbeddingClient embeddingClient,
                               KbVectorProperties properties) {
        this.qdrantClient = qdrantClient;
        this.embeddingClient = embeddingClient;
        this.properties = properties;
    }

    @Override
    public boolean isAvailable() {
        if (!properties.isEnabled()) {
            return false;
        }
        if (!embeddingClient.isConfigured()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastHealthCheckAt < HEALTH_CACHE_MS) {
            return lastHealth;
        }
        boolean healthy;
        try {
            healthy = qdrantClient.isHealthy();
        } catch (RuntimeException ex) {
            healthy = false;
        }
        lastHealth = healthy;
        lastHealthCheckAt = now;
        return healthy;
    }

    @Override
    public List<QdrantClient.Hit> search(String ownerId, List<String> kbIds, String query, int limit) {
        if (!properties.isEnabled()) {
            throw new QdrantUnavailableException("向量检索未启用");
        }
        float[] queryVector = embeddingClient.embed(query);
        return qdrantClient.search(queryVector, ownerId, kbIds, limit);
    }

    /** 供测试/运维强制刷新健康缓存。 */
    public void invalidateHealthCache() {
        lastHealthCheckAt = 0L;
        log.debug("Qdrant 健康缓存已失效");
    }
}
