package com.xiaozhaios.kb.vector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaozhaios.kb.config.KbVectorProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Qdrant REST 轻量客户端：仅使用 JDK 17 {@link HttpClient} + 现有 Jackson，<b>不新增 Maven 依赖</b>。
 *
 * <p>所有网络异常 / 非 2xx 响应统一抛 {@link QdrantUnavailableException}，由上层决定降级。
 * 地址在每次调用前经 {@link QdrantAddressPolicy} 校验（只允许本机/内网）。
 */
@Component
public class QdrantClient {

    private final KbVectorProperties properties;
    private final QdrantAddressPolicy addressPolicy;
    private final ObjectMapper objectMapper;
    private volatile HttpClient httpClient;

    public QdrantClient(KbVectorProperties properties, QdrantAddressPolicy addressPolicy, ObjectMapper objectMapper) {
        this.properties = properties;
        this.addressPolicy = addressPolicy;
        this.objectMapper = objectMapper;
    }

    /** Qdrant 中的一个检索命中。 */
    public record Hit(String pointId, double score, Map<String, Object> payload) {
    }

    /** 待写入的一条向量。 */
    public record Point(String id, float[] vector, Map<String, Object> payload) {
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

    private URI baseUri() {
        // 每次调用重新校验地址，防止运行期被篡改为公网地址
        return addressPolicy.validate();
    }

    /** 健康检查：GET /collections 是否 2xx。 */
    public boolean isHealthy() {
        try {
            request("GET", "/collections", null);
            return true;
        } catch (QdrantUnavailableException ex) {
            return false;
        }
    }

    /** 确保 collection 存在（不存在则创建，维度已定则幂等跳过）。 */
    public void ensureCollection(int dimension) {
        if (dimension <= 0) {
            throw new QdrantUnavailableException("向量维度未知，无法创建 collection");
        }
        String path = "/collections/" + properties.getCollection();
        JsonNode existing = null;
        try {
            existing = request("GET", path, null);
        } catch (QdrantUnavailableException ex) {
            // 404 表示不存在，继续创建；其它错误继续抛出由创建阶段暴露
        }
        if (existing != null) {
            return;
        }
        ObjectNode body = objectMapper.createObjectNode();
        ObjectNode vectors = body.putObject("vectors");
        vectors.put("size", dimension);
        vectors.put("distance", "Cosine");
        request("PUT", path, body.toString());
    }

    /** 批量 upsert（wait=true 保证写入可见）。 */
    public void upsert(List<Point> points) {
        if (points == null || points.isEmpty()) {
            return;
        }
        String path = "/collections/" + properties.getCollection() + "/points?wait=true";
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode arr = body.putArray("points");
        for (Point p : points) {
            ObjectNode node = arr.addObject();
            node.put("id", p.id());
            ArrayNode vec = node.putArray("vector");
            for (float v : p.vector()) {
                vec.add(v);
            }
            node.set("payload", objectMapper.valueToTree(p.payload()));
        }
        request("PUT", path, body.toString());
    }

    /**
     * 向量检索：按 ownerId + 可选 kbIds 过滤（服务端强过滤，权限兜底）。
     */
    public List<Hit> search(float[] queryVector, String ownerId, List<String> kbIds, int limit) {
        if (queryVector == null || queryVector.length == 0) {
            return List.of();
        }
        String path = "/collections/" + properties.getCollection() + "/points/search";
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode vec = body.putArray("vector");
        for (float v : queryVector) {
            vec.add(v);
        }
        body.put("limit", Math.max(1, limit));
        body.put("with_payload", true);
        ObjectNode filter = body.putObject("filter");
        ArrayNode must = filter.putArray("must");
        must.addObject().put("key", "ownerId").putObject("match").put("value", ownerId == null ? "" : ownerId);
        if (kbIds != null && !kbIds.isEmpty()) {
            ObjectNode kbCond = must.addObject();
            kbCond.put("key", "kbId");
            ObjectNode match = kbCond.putObject("match");
            ObjectNode any = match.putObject("any");
            ArrayNode values = any.putArray("values");
            for (String kbId : kbIds) {
                values.add(kbId);
            }
        }
        JsonNode response = request("POST", path, body.toString());
        List<Hit> hits = new ArrayList<>();
        JsonNode result = response.get("result");
        if (result != null && result.isArray()) {
            for (JsonNode item : result) {
                String pointId = item.hasNonNull("id") ? item.get("id").asText() : null;
                double score = item.hasNonNull("score") ? item.get("score").asDouble() : 0.0;
                Map<String, Object> payload = item.hasNonNull("payload")
                        ? objectMapper.convertValue(item.get("payload"), Map.class)
                        : Map.of();
                hits.add(new Hit(pointId, score, payload));
            }
        }
        return hits;
    }

    /** 按文档删除全部向量（文档删除 / 版本更新前的清理）。 */
    public void deleteByDoc(String ownerId, String docId) {
        deleteByFilter("docId", docId, ownerId);
    }

    /** 按修订删除向量（增量更新时清理旧修订）。 */
    public void deleteByRevision(String ownerId, String revisionId) {
        deleteByFilter("revisionId", revisionId, ownerId);
    }

    private void deleteByFilter(String key, String value, String ownerId) {
        if (value == null) {
            return;
        }
        String path = "/collections/" + properties.getCollection() + "/points/delete?wait=true";
        ObjectNode body = objectMapper.createObjectNode();
        ObjectNode filter = body.putObject("filter");
        ArrayNode must = filter.putArray("must");
        must.addObject().put("key", key).putObject("match").put("value", value);
        must.addObject().put("key", "ownerId").putObject("match").put("value", ownerId == null ? "" : ownerId);
        request("POST", path, body.toString());
    }

    /** 删除整个 collection（全量重建第一阶段的清空）。 */
    public void dropCollection() {
        try {
            request("DELETE", "/collections/" + properties.getCollection(), null);
        } catch (QdrantUnavailableException ex) {
            // 不存在时忽略
        }
    }

    private JsonNode request(String method, String path, String body) {
        URI base = baseUri();
        String url = base.toString().replaceAll("/+$", "") + path;
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1000, properties.getReadTimeoutMs())))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json");
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
        builder.method(method, publisher);
        try {
            HttpResponse<String> response = client().send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw new QdrantUnavailableException("Qdrant 返回非 2xx: HTTP " + status);
            }
            String text = response.body();
            if (text == null || text.isBlank()) {
                return objectMapper.createObjectNode();
            }
            return objectMapper.readTree(text);
        } catch (IOException ex) {
            throw new QdrantUnavailableException("Qdrant 请求失败(IO): " + ex.getMessage(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new QdrantUnavailableException("Qdrant 请求被中断", ex);
        }
    }
}
