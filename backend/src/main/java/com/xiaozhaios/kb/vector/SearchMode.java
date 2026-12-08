package com.xiaozhaios.kb.vector;

/**
 * 检索模式。响应中必须如实返回，禁止把降级伪装成向量检索。
 */
public enum SearchMode {

    /** 纯 MySQL ngram 关键词检索（向量未启用，或用户显式要求）。 */
    KEYWORD("KEYWORD"),

    /** 关键词 + 向量 RRF 融合。 */
    HYBRID("HYBRID"),

    /** Qdrant / Embedding 不可用，自动降级为关键词检索。 */
    KEYWORD_FALLBACK("KEYWORD_FALLBACK");

    private final String wireValue;

    SearchMode(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
