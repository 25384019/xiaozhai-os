package com.xiaozhaios.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.provider.service.SecretVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * MCP 客户端传输层：<b>JSON-RPC 2.0 over Streamable HTTP</b>，零新增依赖
 * （JDK 17 {@link HttpClient} + 已有 Jackson）。
 *
 * <p>协议要点（按 MCP 2025-06-18 规范的最小实现）：</p>
 * <ol>
 *   <li>每个请求 POST 到服务端 URL，{@code Content-Type: application/json}，
 *       {@code Accept: application/json, text/event-stream}；</li>
 *   <li>服务端可能回一个 JSON 对象，也可能回 SSE 流（{@code text/event-stream}）；
 *       两种都要能取到与 {@code id} 匹配的那条结果；</li>
 *   <li>{@code initialize} 的响应头可能带 {@code Mcp-Session-Id}，后续请求必须回传；</li>
 *   <li>通知（无 id，如 {@code notifications/initialized}）只要求 202/204。</li>
 * </ol>
 *
 * <p><b>安全边界</b>：每次出站前都过 {@link McpEndpointGuard}（只允许本机/内网），
 * 密钥从 {@code sys_secret_vault} 解密后只活在本次请求的内存在里，从不落日志、
 * 从不写回配置对象。重定向一律不跟随（{@code Redirect.NEVER}），
 * 防止"合法内网地址 302 到公网/元数据地址"绕过地址守卫。</p>
 */
@Component
public class McpJsonRpcClient {

    private static final Logger log = LoggerFactory.getLogger(McpJsonRpcClient.class);

    /** 本客户端声明支持的 MCP 协议版本。 */
    public static final String PROTOCOL_VERSION = "2025-06-18";

    private static final String HEADER_SESSION = "Mcp-Session-Id";

    private final ObjectMapper objectMapper;
    private final McpEndpointGuard endpointGuard;
    private final ObjectProvider<SecretVaultService> secretVaultProvider;
    private final HttpClient httpClient;
    private final AtomicLong requestId = new AtomicLong(1);

    public McpJsonRpcClient(ObjectMapper objectMapper,
                            McpEndpointGuard endpointGuard,
                            ObjectProvider<SecretVaultService> secretVaultProvider) {
        this.objectMapper = objectMapper;
        this.endpointGuard = endpointGuard;
        this.secretVaultProvider = secretVaultProvider;
        this.httpClient = HttpClient.newBuilder()
                // 连接超时单独设小一点，避免端点不可达时把请求线程挂很久
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** 一次调用的结果：解析后的 {@code result} 节点 + 会话 ID + 耗时。 */
    public record RpcResult(JsonNode result, String sessionId, long latencyMs) {
    }

    /**
     * 发起一次 JSON-RPC 调用。
     *
     * @param ownerId 归属用户（用于解密密钥；越权读不到密钥）
     * @param config  服务端配置
     * @param method  JSON-RPC 方法名，如 {@code tools/list}
     * @param params  参数节点（可为 null）
     * @param sessionId 已建立的会话 ID（initialize 时传 null）
     */
    public RpcResult call(String ownerId, McpServerConfig config, String method,
                         JsonNode params, String sessionId) {
        config.transport().assertSupported();
        URI uri = endpointGuard.validateAndNormalize(config.url());

        long id = requestId.getAndIncrement();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        body.put("method", method);
        if (params != null && !params.isNull()) {
            body.put("params", params);
        }

        HttpRequest request = buildRequest(uri, config, body, sessionId, ownerId);
        long startNs = System.nanoTime();
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException ex) {
            throw new McpException(McpErrorKind.TIMEOUT,
                    "调用 MCP 服务超时（" + config.timeoutMs() + "ms）：" + method, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new McpException(McpErrorKind.REMOTE_ERROR, "调用 MCP 服务被中断：" + method, ex);
        } catch (Exception ex) {
            throw new McpException(McpErrorKind.REMOTE_ERROR,
                    "调用 MCP 服务失败：" + method + " -> " + ex.getMessage(), ex);
        }

        long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        int status = response.statusCode();
        String responseSessionId = response.headers().firstValue(HEADER_SESSION).orElse(sessionId);

        if (status == 401 || status == 403) {
            closeQuietly(response.body());
            throw new McpException(McpErrorKind.AUTH_FAILED,
                    "MCP 服务认证失败（HTTP " + status + "），请检查密钥引用是否有效");
        }
        if (status == 429) {
            closeQuietly(response.body());
            throw new McpException(McpErrorKind.RATE_LIMITED, "MCP 服务限流（HTTP 429），请稍后重试");
        }
        if (status < 200 || status >= 300) {
            closeQuietly(response.body());
            throw new McpException(McpErrorKind.REMOTE_ERROR, "MCP 服务返回 HTTP " + status);
        }

        String contentType = response.headers().firstValue("content-type").orElse("");
        JsonNode responseNode = isEventStream(contentType)
                ? readFromEventStream(response.body(), id, config.timeoutMs())
                : readSingleJson(response.body());

        if (responseNode == null || responseNode.isNull()) {
            throw new McpException(McpErrorKind.PROTOCOL_ERROR,
                    "MCP 服务未返回与请求 id=" + id + " 匹配的 JSON-RPC 响应");
        }

        JsonNode error = responseNode.path("error");
        if (error.isObject() && !error.isNull() && !error.isEmpty()) {
            int code = error.path("code").asInt(-1);
            String message = error.path("message").asText("服务端未给出错误信息");
            throw new McpException(McpErrorKind.RPC_ERROR,
                    "MCP 服务端错误（code=" + code + "）：" + message);
        }
        JsonNode result = responseNode.path("result");
        if (result.isMissingNode()) {
            throw new McpException(McpErrorKind.PROTOCOL_ERROR,
                    "MCP 响应缺少 result 字段（jsonrpc=" + responseNode.path("jsonrpc").asText("?") + "）");
        }
        return new RpcResult(result, responseSessionId, latencyMs);
    }

    /**
     * 发送通知（无 id，无响应体）。失败不抛给主流程，只记日志——
     * 通知失败不应让一次已经成功的调用变成失败。
     */
    public void notify(String ownerId, McpServerConfig config, String method,
                       JsonNode params, String sessionId) {
        try {
            config.transport().assertSupported();
            URI uri = endpointGuard.validateAndNormalize(config.url());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("jsonrpc", "2.0");
            body.put("method", method);
            if (params != null && !params.isNull()) {
                body.put("params", params);
            }
            HttpRequest request = buildRequest(uri, config, body, sessionId, ownerId);
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("MCP 通知被拒绝 server={} method={} status={}",
                        config.serverId(), method, response.statusCode());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("MCP 通知被中断 server={} method={}", config.serverId(), method);
        } catch (Exception ex) {
            log.warn("MCP 通知发送失败 server={} method={}: {}",
                    config.serverId(), method, ex.getMessage());
        }
    }

    private HttpRequest buildRequest(URI uri, McpServerConfig config,
                                     Map<String, Object> body, String sessionId, String ownerId) {
        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (Exception ex) {
            throw new McpException(McpErrorKind.PROTOCOL_ERROR, "序列化 JSON-RPC 请求失败", ex);
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(config.timeoutMs()))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        if (sessionId != null && !sessionId.isBlank()) {
            builder.header(HEADER_SESSION, sessionId);
        }
        if (config.hasSecret()) {
            builder.header("Authorization", "Bearer " + resolveSecret(ownerId, config));
        }
        return builder.build();
    }

    /**
     * 从密钥保险箱解密 MCP 密钥。
     *
     * <p>越权口径：密钥属于 owner，其它用户即使拿到 {@code secretRefId} 也解不出——
     * 由 {@code SecretVaultService.loadPlaintext} 的 owner 过滤保证，失败统一 404。</p>
     */
    private String resolveSecret(String ownerId, McpServerConfig config) {
        SecretVaultService vault = secretVaultProvider.getIfAvailable();
        if (vault == null) {
            throw new McpException(McpErrorKind.POLICY_BLOCKED,
                    "密钥保险箱不可用，无法读取 MCP 密钥引用 " + config.secretRefId());
        }
        try {
            return vault.loadPlaintext(ownerId, config.secretRefId());
        } catch (BizException ex) {
            throw new McpException(McpErrorKind.AUTH_FAILED,
                    "无法读取 MCP 密钥引用 " + config.secretRefId() + "（不存在、已吊销或不属于当前用户）", ex);
        }
    }

    private static boolean isEventStream(String contentType) {
        return contentType != null
                && contentType.toLowerCase(java.util.Locale.ROOT).contains("text/event-stream");
    }

    /** 普通 JSON 响应：整段落盘再解析。 */
    private JsonNode readSingleJson(InputStream stream) {
        try (InputStream in = stream) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                return null;
            }
            return objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new McpException(McpErrorKind.PROTOCOL_ERROR, "解析 MCP JSON 响应失败", ex);
        }
    }

    /**
     * SSE 响应：逐行读 {@code data:} 负载，找到 {@code id} 匹配的那条即停止。
     *
     * <p>为什么必须"按 id 匹配"而不是"取最后一条"：Streamable HTTP 允许服务端在
     * 同一条流里先推通知、后推响应，取最后一条在服务端追加通知时就会错位。</p>
     */
    private JsonNode readFromEventStream(InputStream stream, long expectedId, int timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder payload = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (System.currentTimeMillis() > deadline) {
                    throw new McpException(McpErrorKind.TIMEOUT,
                            "读取 MCP SSE 流超时（" + timeoutMs + "ms）");
                }
                if (line.isEmpty()) {
                    JsonNode matched = matchPayload(payload.toString(), expectedId);
                    if (matched != null) {
                        return matched;
                    }
                    payload.setLength(0);
                    continue;
                }
                if (line.startsWith("data:")) {
                    if (payload.length() > 0) {
                        payload.append('\n');
                    }
                    payload.append(line.substring(5).trim());
                }
                // 其它字段（event: / id: / retry: / 注释 :）一律忽略
            }
            return matchPayload(payload.toString(), expectedId);
        } catch (McpException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new McpException(McpErrorKind.PROTOCOL_ERROR, "读取 MCP SSE 流失败", ex);
        }
    }

    private JsonNode matchPayload(String payload, long expectedId) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(payload);
        } catch (Exception ex) {
            // 不是合法 JSON 的事件（例如纯文本通知）直接跳过，不当作协议错误
            return null;
        }
        if (node.isObject() && node.hasNonNull("id") && node.get("id").asLong(-1) == expectedId) {
            return node;
        }
        return null;
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (Exception ignored) {
            // 关闭失败无需处理
        }
    }
}