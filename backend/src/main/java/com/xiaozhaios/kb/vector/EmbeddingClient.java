package com.xiaozhaios.kb.vector;

/**
 * Embedding 客户端抽象：便于替换供应商、离线测试与降级判定。
 */
public interface EmbeddingClient {

    /** 是否已配置可用（端点 + 模型 + 凭据齐备）。 */
    boolean isConfigured();

    /** 模型版本标识，写入向量索引状态用于版本记录。 */
    String modelVersion();

    /** 向量维度；0 表示未知（由首次响应探测）。 */
    int dimension();

    /**
     * 计算单条文本向量。失败抛出 {@link EmbeddingException}。
     */
    float[] embed(String text);
}
