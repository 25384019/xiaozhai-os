package com.xiaozhaios.kb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 知识库语义检索（Qdrant）配置。
 *
 * <p>安全约定：
 * <ul>
 *   <li>{@code qdrant-url} 只允许本机 / 内网地址，由 {@code QdrantAddressPolicy} 强制校验；</li>
 *   <li>Embedding 的 API Key 不落配置明文：优先读取环境变量 {@code api-key-env} 指定的环境变量，
 *       否则通过现有 {@code SecretVaultService}（AES-GCM 加密库）按 {@code secret-ref-id} + {@code owner-id} 解密获取。</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "xiaozhai.kb.vector")
public class KbVectorProperties {

    /** 总开关：默认关闭，关闭时不产生任何向量相关副作用。 */
    private boolean enabled = false;

    /** Qdrant REST 地址，仅允许本机/内网。 */
    private String qdrantUrl = "http://127.0.0.1:6333";

    /** Qdrant collection 名称。 */
    private String collection = "xiaozhai_kb";

    /** 连接超时（毫秒）。 */
    private int connectTimeoutMs = 3000;

    /** 读超时（毫秒）。 */
    private int readTimeoutMs = 8000;

    /** 单次 upsert 的向量条数。 */
    private int upsertBatchSize = 64;

    /** 索引失败最大重试次数。 */
    private int maxRetry = 3;

    private Embedding embedding = new Embedding();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getQdrantUrl() {
        return qdrantUrl;
    }

    public void setQdrantUrl(String qdrantUrl) {
        this.qdrantUrl = qdrantUrl;
    }

    public String getCollection() {
        return collection;
    }

    public void setCollection(String collection) {
        this.collection = collection;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public int getUpsertBatchSize() {
        return upsertBatchSize;
    }

    public void setUpsertBatchSize(int upsertBatchSize) {
        this.upsertBatchSize = upsertBatchSize;
    }

    public int getMaxRetry() {
        return maxRetry;
    }

    public void setMaxRetry(int maxRetry) {
        this.maxRetry = maxRetry;
    }

    public Embedding getEmbedding() {
        return embedding;
    }

    public void setEmbedding(Embedding embedding) {
        this.embedding = embedding;
    }

    public static class Embedding {

        /** OpenAI 兼容 embedding 端点，例如 https://api.openai.com/v1 或内网网关。 */
        private String baseUrl = "";

        /** 模型名，例如 text-embedding-3-small。 */
        private String model = "";

        /** 向量维度；0 表示由首次响应自动探测。 */
        private int dimension = 0;

        /** 存放 API Key 的环境变量名（优先）。 */
        private String apiKeyEnv = "KB_EMBEDDING_API_KEY";

        /** 现有加密密钥库中的凭据引用 ID（次选）。 */
        private String secretRefId = "";

        /** 凭据归属用户 ID（与 secretRefId 配套）。 */
        private String ownerId = "";

        /** 仅离线验证用：内置确定性本地哈希向量（非语义），标记为 mock，默认关闭。 */
        private boolean mock = false;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public int getDimension() {
            return dimension;
        }

        public void setDimension(int dimension) {
            this.dimension = dimension;
        }

        public String getApiKeyEnv() {
            return apiKeyEnv;
        }

        public void setApiKeyEnv(String apiKeyEnv) {
            this.apiKeyEnv = apiKeyEnv;
        }

        public String getSecretRefId() {
            return secretRefId;
        }

        public void setSecretRefId(String secretRefId) {
            this.secretRefId = secretRefId;
        }

        public String getOwnerId() {
            return ownerId;
        }

        public void setOwnerId(String ownerId) {
            this.ownerId = ownerId;
        }

        public boolean isMock() {
            return mock;
        }

        public void setMock(boolean mock) {
            this.mock = mock;
        }
    }
}
