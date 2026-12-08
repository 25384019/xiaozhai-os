package com.xiaozhaios.kb.vector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaozhaios.kb.config.KbVectorProperties;
import com.xiaozhaios.provider.service.SecretVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;

/**
 * 可配置的 OpenAI 兼容 Embedding 客户端（JDK HttpClient + Jackson，零新依赖）。
 *
 * <p>API Key 解析顺序（都走现有加密/配置体系，绝不硬编码明文）：
 * <ol>
 *   <li>环境变量（{@code xiaozhai.kb.vector.embedding.api-key-env} 指定，默认 {@code KB_EMBEDDING_API_KEY}）；</li>
 *   <li>现有 {@link SecretVaultService}（AES-GCM 加密库）按 {@code secret-ref-id} + {@code owner-id} 解密。</li>
 * </ol>
 *
 * <p>{@code embedding.mock=true} 时启用内置确定性哈希向量，仅用于离线部署联调，
 * 模型版本记为 {@code mock-hash-v1}，绝不冒充真实语义模型。
 */
@Component
public class ConfiguredEmbeddingClient implements EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(ConfiguredEmbeddingClient.class);
    private static final int MOCK_DIM = 64;

    private final KbVectorProperties properties;
    private final ObjectMapper objectMapper;
    private final SecretVaultService secretVaultService;
    private volatile HttpClient httpClient;
    private volatile int detectedDimension;

    public ConfiguredEmbeddingClient(KbVectorProperties properties,
                                     ObjectMapper objectMapper,
                                     SecretVaultService secretVaultService) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.secretVaultService = secretVaultService;
        this.detectedDimension = properties.getEmbedding().getDimension();
    }

    private KbVectorProperties.Embedding cfg() {
        return properties.getEmbedding();
    }

    @Override
    public boolean isConfigured() {
        if (cfg().isMock()) {
            return true;
        }
        if (isBlank(cfg().getBaseUrl()) || isBlank(cfg().getModel())) {
            return false;
        }
        try {
            return !isBlank(resolveApiKey());
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Override
    public String modelVersion() {
        return cfg().isMock() ? "mock-hash-v1" : cfg().getModel();
    }

    @Override
    public int dimension() {
        return detectedDimension > 0 ? detectedDimension : cfg().getDimension();
    }

    @Override
    public float[] embed(String text) {
        if (isBlank(text)) {
            return new float[Math.max(dimension(), 1)];
        }
        if (cfg().isMock()) {
            return mockEmbed(text);
        }
        return remoteEmbed(text);
    }

    private float[] remoteEmbed(String text) {
        String apiKey = resolveApiKey();
        if (isBlank(apiKey)) {
            throw new EmbeddingException("未配置 Embedding API Key", false);
        }
        String url = cfg().getBaseUrl().replaceAll("/+$", "") + "/embeddings";
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", cfg().getModel());
        body.put("input", text);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1000, properties.getReadTimeoutMs())))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = client().send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new EmbeddingException("Embedding 请求失败(IO): " + ex.getMessage(), true, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new EmbeddingException("Embedding 请求被中断", true, ex);
        }
        int status = response.statusCode();
        if (status == 401 || status == 403) {
            throw new EmbeddingException("Embedding 认证失败(HTTP " + status + ")，请检查 API Key", false);
        }
        if (status == 429) {
            throw new EmbeddingException("Embedding 触发限流(HTTP 429)", true);
        }
        if (status >= 500) {
            throw new EmbeddingException("Embedding 服务端错误(HTTP " + status + ")", true);
        }
        if (status < 200 || status >= 300) {
            throw new EmbeddingException("Embedding 返回非 2xx: HTTP " + status, false);
        }
        try {
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode embedding = root.path("data").path(0).path("embedding");
            if (!embedding.isArray() || embedding.isEmpty()) {
                throw new EmbeddingException("Embedding 响应缺少向量", false);
            }
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < embedding.size(); i++) {
                vector[i] = (float) embedding.get(i).asDouble();
            }
            detectedDimension = vector.length;
            return vector;
        } catch (IOException ex) {
            throw new EmbeddingException("Embedding 响应解析失败", false, ex);
        }
    }

    /** 确定性本地哈希向量（非语义，仅供离线验证向量管线连通性）。 */
    private float[] mockEmbed(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            float[] vector = new float[MOCK_DIM];
            for (int i = 0; i < MOCK_DIM; i++) {
                byte[] digest = md.digest((text + "|" + i).getBytes(StandardCharsets.UTF_8));
                int v = ((digest[0] & 0xFF) << 8 | (digest[1] & 0xFF)) - 32768;
                vector[i] = v / 32768.0f;
            }
            // L2 归一化
            double norm = 0;
            for (float v : vector) {
                norm += (double) v * v;
            }
            norm = Math.sqrt(norm);
            if (norm > 0) {
                for (int i = 0; i < vector.length; i++) {
                    vector[i] = (float) (vector[i] / norm);
                }
            }
            detectedDimension = MOCK_DIM;
            return vector;
        } catch (Exception ex) {
            throw new EmbeddingException("本地 mock 向量计算失败", false, ex);
        }
    }

    private String resolveApiKey() {
        String envName = cfg().getApiKeyEnv();
        if (!isBlank(envName)) {
            String fromEnv = System.getenv(envName);
            if (!isBlank(fromEnv)) {
                return fromEnv.trim();
            }
        }
        if (!isBlank(cfg().getSecretRefId()) && !isBlank(cfg().getOwnerId())) {
            try {
                return secretVaultService.loadPlaintext(cfg().getOwnerId(), cfg().getSecretRefId());
            } catch (RuntimeException ex) {
                log.debug("从密钥库读取 Embedding Key 失败: {}", ex.getMessage());
                return null;
            }
        }
        return null;
    }

    private HttpClient client() {
        HttpClient existing = httpClient;
        if (existing == null) {
            synchronized (this) {
                if (httpClient == null) {
                    httpClient = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofMillis(Math.max(500, properties.getConnectTimeoutMs())))
                            .followRedirects(HttpClient.Redirect.NEVER)
                            .build();
                }
                existing = httpClient;
            }
        }
        return existing;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
