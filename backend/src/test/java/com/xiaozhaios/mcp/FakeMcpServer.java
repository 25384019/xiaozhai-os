package com.xiaozhaios.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 假的 MCP 服务端（JDK 内置 {@code com.sun.net.httpserver}，零外网依赖）。
 *
 * <p>刻意实现成"真实的小型 MCP 服务端"而不是 mock 对象：
 * 它会真的收 JSON-RPC、真的回 {@code Mcp-Session-Id}、真的可以用 SSE 或纯 JSON 两种方式回包。
 * 这样 {@link McpJsonRpcClient} 的传输、会话、SSE 解析路径都是被<b>真实网络调用</b>验证的，
 * 而不是"假装调用"。</p>
 *
 * <p>可配置项：</p>
 * <ul>
 *   <li>{@code sse}：是否用 {@code text/event-stream} 回包（测两条解析分支）；</li>
 *   <li>{@code failStatus}：让 initialize 直接返回某个 HTTP 状态（测 401/429/超时分类）；</li>
 *   <li>{@code delayMs}：每次响应前人为延迟（测超时）；</li>
 *   <li>{@code requireToken}：校验 Authorization Bearer（测密钥引用链路）。</li>
 * </ul>
 */
final class FakeMcpServer implements AutoCloseable {

    /** 记录收到的请求，供断言"调用确实发生过（且次数正确）"。 */
    final List<ReceivedRequest> received = new ArrayList<>();

    record ReceivedRequest(String method, JsonNode params, String sessionHeader, String authHeader) {
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpServer server;
    private final AtomicInteger toolCallCount = new AtomicInteger();
    private final String sessionId = "sess_fake_" + System.nanoTime();
    private volatile boolean sse = false;
    private volatile int failStatus = 200;
    private volatile long delayMs = 0;
    private volatile String requireToken = null;
    /** >0 时 tools/list 按页返回并带 nextCursor（测客户端是否真正翻页）。 */
    private volatile int toolPageSize = 0;

    FakeMcpServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
    }

    FakeMcpServer withSse(boolean value) {
        this.sse = value;
        return this;
    }

    FakeMcpServer withFailStatus(int status) {
        this.failStatus = status;
        return this;
    }

    FakeMcpServer withDelayMs(long delay) {
        this.delayMs = delay;
        return this;
    }

    FakeMcpServer withRequiredToken(String token) {
        this.requireToken = token;
        return this;
    }

    FakeMcpServer withToolPageSize(int size) {
        this.toolPageSize = size;
        return this;
    }

    /** 与真实 Streamable HTTP 端点等价的 URL。 */
    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
    }

    int toolCallCount() {
        return toolCallCount.get();
    }

    long initializeCount() {
        synchronized (received) {
            return received.stream().filter(r -> "initialize".equals(r.method())).count();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ------------------------------------------------------------------

    private void handle(HttpExchange exchange) throws IOException {
        try {
            if (delayMs > 0) {
                Thread.sleep(delayMs);
            }
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            JsonNode request = bodyBytes.length == 0 ? null
                    : objectMapper.readTree(new String(bodyBytes, StandardCharsets.UTF_8));

            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (requireToken != null && !("Bearer " + requireToken).equals(auth)) {
                respond(exchange, 401, "application/json",
                        "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"unauthorized\"}}");
                return;
            }
            if (failStatus != 200) {
                respond(exchange, failStatus, "application/json",
                        "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":" + failStatus
                                + ",\"message\":\"forced failure\"}}");
                return;
            }

            String method = request == null ? "" : request.path("method").asText("");
            String sessionHeader = exchange.getRequestHeaders().getFirst("Mcp-Session-Id");
            synchronized (received) {
                received.add(new ReceivedRequest(method, request == null ? null : request.path("params"),
                        sessionHeader, auth));
            }

            boolean notification = request == null || !request.hasNonNull("id");
            if (notification) {
                exchange.getResponseHeaders().add("Mcp-Session-Id", sessionId);
                respond(exchange, 202, "application/json", "");
                return;
            }

            JsonNode idNode = request.get("id");
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("jsonrpc", "2.0");
            response.put("id", idNode.asLong());

            switch (method) {
                case "initialize" -> response.put("result", initializeResult());
                case "tools/list" -> response.put("result", toolsListResult(request.path("params")));
                case "tools/call" -> {
                    toolCallCount.incrementAndGet();
                    response.put("result", toolCallResult(request.path("params")));
                }
                default -> {
                    Map<String, Object> error = new LinkedHashMap<>();
                    error.put("code", -32601);
                    error.put("message", "Method not found: " + method);
                    response.put("error", error);
                }
            }

            String json = objectMapper.writeValueAsString(response);
            if (sse) {
                // SSE 形态：先推一条通知（id 不匹配），再推真正的响应，验证"按 id 匹配"而非"取最后一条"
                StringBuilder sb = new StringBuilder();
                sb.append("event: message\n");
                sb.append("data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{}}\n\n");
                sb.append("event: message\n");
                sb.append("data: ").append(json).append("\n\n");
                exchange.getResponseHeaders().add("Mcp-Session-Id", sessionId);
                respond(exchange, 200, "text/event-stream", sb.toString());
            } else {
                exchange.getResponseHeaders().add("Mcp-Session-Id", sessionId);
                respond(exchange, 200, "application/json", json);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            respond(exchange, 500, "application/json",
                    "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32603,\"message\":\"server error\"}}");
        } finally {
            exchange.close();
        }
    }

    private Map<String, Object> initializeResult() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", McpJsonRpcClient.PROTOCOL_VERSION);
        result.put("serverInfo", Map.of("name", "fake-mcp-server", "version", "0.9.0"));
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        return result;
    }

    private Map<String, Object> toolsListResult(JsonNode params) {
        Map<String, Object> searchSchema = new LinkedHashMap<>();
        searchSchema.put("type", "object");
        searchSchema.put("required", List.of("query"));
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("query", Map.of("type", "string", "minLength", 1));
        props.put("limit", Map.of("type", "integer", "minimum", 1, "maximum", 50));
        props.put("mode", Map.of("type", "string", "enum", List.of("FAST", "DEEP")));
        searchSchema.put("properties", props);

        Map<String, Object> searchTool = new LinkedHashMap<>();
        searchTool.put("name", "search_docs");
        searchTool.put("description", "在远端文档库中检索");
        searchTool.put("inputSchema", searchSchema);

        Map<String, Object> pingTool = new LinkedHashMap<>();
        pingTool.put("name", "ping");
        pingTool.put("description", "健康检查");
        pingTool.put("inputSchema", Map.of("type", "object"));

        // 该工具总是返回 isError=true：用于验证「工具业务失败」被当作正常结果解析，而不是协议异常
        Map<String, Object> failTool = new LinkedHashMap<>();
        failTool.put("name", "fail_tool");
        failTool.put("description", "总是返回业务错误的工具");
        failTool.put("inputSchema", Map.of("type", "object"));

        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> all = List.of(searchTool, pingTool, failTool);
        int pageSize = toolPageSize;
        if (pageSize <= 0) {
            result.put("tools", all);
            return result;
        }
        // 分页形态：按 cursor 切页，末页不返回 nextCursor
        int start = 0;
        String cursor = params == null ? "" : params.path("cursor").asText("");
        if ("page_1".equals(cursor)) {
            start = pageSize;
        } else if ("page_2".equals(cursor)) {
            start = pageSize * 2;
        }
        int end = Math.min(all.size(), start + pageSize);
        result.put("tools", start >= all.size() ? List.of() : all.subList(start, end));
        if (end < all.size()) {
            result.put("nextCursor", "page_" + (end / pageSize));
        }
        return result;
    }

    private Map<String, Object> toolCallResult(JsonNode params) {
        String name = params == null ? "" : params.path("name").asText("");
        JsonNode args = params == null ? null : params.path("arguments");
        Map<String, Object> result = new LinkedHashMap<>();
        if ("ping".equals(name)) {
            result.put("content", List.of(Map.of("type", "text", "text", "pong")));
            result.put("isError", false);
            return result;
        }
        if ("fail_tool".equals(name)) {
            result.put("content", List.of(Map.of("type", "text", "text", "工具内部失败：查无此项")));
            result.put("isError", true);
            return result;
        }
        String query = args == null ? "" : args.path("query").asText("");
        result.put("content", List.of(
                Map.of("type", "text", "text", "命中 2 条：关于「" + query + "」的文档"),
                Map.of("type", "text", "text", "第二段摘要")));
        result.put("structuredContent", Map.of("hitCount", 2, "query", query));
        result.put("isError", false);
        return result;
    }

    private void respond(HttpExchange exchange, int status, String contentType, String body)
            throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
        if (payload.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        }
    }
}