package com.xiaozhaios.provider.spi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.OutboundUrlValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Standard OpenAI-compatible HTTPS direct adapter.
 * Validates outbound URLs against SSRF rules before every network request.
 */
@Component
public class OpenAiCompatibleProvider implements AiModelClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleProvider.class);

    private final OutboundUrlValidator urlValidator;
    private final ObjectMapper objectMapper;
    private final XiaoZhaiProperties properties;
    private final HttpClient httpClient;

    public OpenAiCompatibleProvider(OutboundUrlValidator urlValidator,
                                    ObjectMapper objectMapper,
                                    XiaoZhaiProperties properties) {
        this.urlValidator = urlValidator;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getSecurity().getOutbound().getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public boolean supports(ProviderEndpoint endpoint) {
        return endpoint != null && !endpoint.mock()
                && endpoint.baseUrl() != null
                && (endpoint.baseUrl().startsWith("https://") || endpoint.baseUrl().startsWith("http://"));
    }

    @Override
    public ProbeResult probe(ProviderEndpoint endpoint) {
        long startNs = System.nanoTime();
        URI targetUri = resolveEndpointUri(endpoint.baseUrl(), "/models");

        HttpRequest httpRequest = HttpRequest.newBuilder(targetUri)
                .timeout(Duration.ofMillis(properties.getSecurity().getOutbound().getConnectTimeoutMs()))
                .header("Authorization", "Bearer " + safeKey(endpoint.apiKeyPlaintext()))
                .header("Accept", "application/json")
                .GET()
                .build();

        Map<String, String> caps = new LinkedHashMap<>();
        caps.put("streaming", "UNKNOWN");
        caps.put("tools", "UNKNOWN");
        caps.put("vision", "UNKNOWN");

        try {
            HttpResponse<String> resp = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            int code = resp.statusCode();
            if (code >= 200 && code < 300) {
                caps.put("streaming", "VERIFIED");
                return new ProbeResult("AVAILABLE", latencyMs, caps);
            }
            if (code == 401 || code == 403) {
                return new ProbeResult("AUTH_FAILED", latencyMs, caps);
            }
            if (code == 429) {
                return new ProbeResult("RATE_LIMITED", latencyMs, caps);
            }
            return new ProbeResult("ERROR", latencyMs, caps);
        } catch (HttpTimeoutException e) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            return new ProbeResult("TIMEOUT", latencyMs, caps);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            return new ProbeResult("ERROR", latencyMs, caps);
        }
    }

    @Override
    public ChatCompletionResult streamChat(ProviderEndpoint endpoint,
                                           ChatRequest request,
                                           Consumer<StreamChunk> onChunk) {
        long startNs = System.nanoTime();
        URI targetUri = resolveEndpointUri(endpoint.baseUrl(), "/chat/completions");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", request.model() != null ? request.model() : endpoint.defaultModel());
        payload.put("stream", true);
        // 缺陷修复（P0 补全定点开发）：请求上游在流式响应末尾回传 usage。
        // 不传这个参数时大多数 OpenAI 兼容服务（含本项目实测的 euueu.com）返回的
        // promptTokens/completionTokens 恒为 null，导致 Token 预算与计费无法统计。
        // include_usage=true 后上游会在最后一个 chunk 带 usage 字段（实测 33/20/53）。
        payload.put("stream_options", Map.of("include_usage", true));
        List<Map<String, String>> msgs = new ArrayList<>();
        for (ChatMessageItem m : request.messages()) {
            msgs.add(Map.of("role", m.role(), "content", m.content()));
        }
        payload.put("messages", msgs);
        // 功能修复：真实模型必须能发起工具调用，否则 Agent 规划永远只能退化成只读检索。
        // OpenAI 兼容协议的 function calling 格式：tools[].function.{name,description,parameters}。
        if (request.tools() != null && !request.tools().isEmpty()) {
            List<Map<String, Object>> tools = new ArrayList<>(request.tools().size());
            for (ToolSpec spec : request.tools()) {
                Map<String, Object> function = new LinkedHashMap<>();
                function.put("name", spec.toolKey());
                function.put("description", spec.description() == null ? "" : spec.description());
                function.put("parameters", spec.inputSchema() == null
                        ? Map.of("type", "object", "properties", Map.of())
                        : spec.inputSchema());
                tools.add(Map.of("type", "function", "function", function));
            }
            payload.put("tools", tools);
            payload.put("tool_choice", "auto");
        }

        try {
            String jsonBody = objectMapper.writeValueAsString(payload);
            HttpRequest httpRequest = HttpRequest.newBuilder(targetUri)
                    .timeout(Duration.ofMillis(properties.getSecurity().getOutbound().getReadTimeoutMs()))
                    .header("Authorization", "Bearer " + safeKey(endpoint.apiKeyPlaintext()))
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            int statusCode = response.statusCode();
            if (statusCode == 401 || statusCode == 403) {
                throw new BizException(ErrorCode.PROVIDER_AUTH_FAILED);
            }
            if (statusCode == 429) {
                throw new BizException(ErrorCode.PROVIDER_RATE_LIMITED);
            }
            if (statusCode < 200 || statusCode >= 300) {
                throw new BizException(ErrorCode.PROVIDER_STREAM_INTERRUPTED, "模型供应商返回 HTTP " + statusCode);
            }

            StringBuilder fullText = new StringBuilder();
            long firstTokenMs = 0L;
            String finishReason = "stop";
            int chunkIdx = 0;
            Long promptTokens = null;
            Long completionTokens = null;
            // 工具调用在流式响应里是分片到达的：同一 index 的 name/arguments 需要跨帧累积。
            Map<Integer, ToolCallAccumulator> toolCallsByIndex = new LinkedHashMap<>();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if (data.isEmpty()) {
                        continue;
                    }
                    if ("[DONE]".equals(data)) {
                        if (onChunk != null) {
                            onChunk.accept(new StreamChunk(chunkIdx, "", null, true, finishReason));
                        }
                        break;
                    }
                    JsonNode root = objectMapper.readTree(data);
                    // usage 通常出现在最后一帧（choices 可能为空数组），需要单独取
                    JsonNode usage = root.path("usage");
                    if (usage.isObject() && !usage.isNull()) {
                        if (usage.hasNonNull("prompt_tokens")) {
                            promptTokens = usage.get("prompt_tokens").asLong();
                        }
                        if (usage.hasNonNull("completion_tokens")) {
                            completionTokens = usage.get("completion_tokens").asLong();
                        }
                    }
                    JsonNode choices = root.path("choices");
                    if (choices.isArray() && !choices.isEmpty()) {
                        JsonNode choice0 = choices.get(0);
                        JsonNode delta = choice0.path("delta");
                        if (delta.hasNonNull("content")) {
                            String deltaText = delta.get("content").asText();
                            if (!deltaText.isEmpty()) {
                                if (firstTokenMs == 0L) {
                                    firstTokenMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
                                }
                                fullText.append(deltaText);
                                if (onChunk != null) {
                                    onChunk.accept(new StreamChunk(chunkIdx++, deltaText, null, false, null));
                                }
                            }
                        }
                        JsonNode toolCallDeltas = delta.path("tool_calls");
                        if (toolCallDeltas.isArray()) {
                            for (JsonNode toolDelta : toolCallDeltas) {
                                int index = toolDelta.path("index").asInt(0);
                                ToolCallAccumulator accumulator = toolCallsByIndex.computeIfAbsent(
                                        index, ignored -> new ToolCallAccumulator());
                                if (toolDelta.hasNonNull("id")) {
                                    accumulator.callId.append(toolDelta.get("id").asText());
                                }
                                JsonNode function = toolDelta.path("function");
                                if (function.hasNonNull("name")) {
                                    accumulator.toolKey.append(function.get("name").asText());
                                }
                                if (function.hasNonNull("arguments")) {
                                    accumulator.arguments.append(function.get("arguments").asText());
                                }
                            }
                        }
                        if (choice0.hasNonNull("finish_reason")) {
                            finishReason = choice0.get("finish_reason").asText();
                        }
                    }
                }
            }

            List<ToolCallInvocation> toolCalls = toolCallsByIndex.values().stream()
                    .map(ToolCallAccumulator::toInvocation)
                    .toList();
            long totalMs = Math.max(firstTokenMs, (System.nanoTime() - startNs) / 1_000_000L);
            return new ChatCompletionResult(fullText.toString(), toolCalls, promptTokens, completionTokens,
                    false, firstTokenMs, totalMs, finishReason);
        } catch (BizException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new BizException(ErrorCode.PROVIDER_TIMEOUT);
        } catch (Exception e) {
            // 不把 e.getMessage() 回传：它可能带上游主机名/URL/内部实现细节（错误信息泄露）。
            // 原始异常只写日志，客户端只拿到稳定错误码 + 通用文案。
            log.warn("model stream call failed", e);
            throw new BizException(ErrorCode.PROVIDER_STREAM_INTERRUPTED);
        }
    }

    /** 累积一个流式 function call 的 id/name/arguments 分片。 */
    private static final class ToolCallAccumulator {
        private final StringBuilder callId = new StringBuilder();
        private final StringBuilder toolKey = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();

        private ToolCallInvocation toInvocation() {
            return new ToolCallInvocation(callId.toString(), toolKey.toString(), arguments.toString());
        }
    }

    private URI resolveEndpointUri(String baseUrl, String suffixPath) {
        URI validatedBase = urlValidator.validateAndNormalize(baseUrl);
        String baseStr = validatedBase.toString();
        if (baseStr.endsWith("/")) {
            baseStr = baseStr.substring(0, baseStr.length() - 1);
        }
        String full = baseStr + suffixPath;
        return urlValidator.validateAndNormalize(full);
    }

    private static String safeKey(String key) {
        return key != null ? key : "";
    }
}
