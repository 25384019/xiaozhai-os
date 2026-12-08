package com.xiaozhaios.kb.vector;

import java.util.List;

/**
 * 向量召回端口：供混合检索编排解耦具体实现，便于单元测试注入假实现。
 */
public interface VectorRetriever {

    /** 向量检索是否可用（开关开、Embedding 就绪、Qdrant 健康）。 */
    boolean isAvailable();

    /**
     * 向量召回。不可用时抛 {@link QdrantUnavailableException}，由调用方降级。
     */
    List<QdrantClient.Hit> search(String ownerId, List<String> kbIds, String query, int limit);
}
