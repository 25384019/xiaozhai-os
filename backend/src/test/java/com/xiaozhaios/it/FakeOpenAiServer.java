package com.xiaozhaios.it;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * 本地假 OpenAI 兼容 HTTP 服务（仅用 JDK 自带 com.sun.net.httpserver，零新增依赖）。
 *
 * <p>供 P0 PARTIAL 补证据集成测试使用，可控制返回：</p>
 * <ul>
 *   <li>{@code /models} GET —— 401 / 429 / 超时 / 200，用于验证错误可分辨（AC-PROV-002）；</li>
 *   <li>{@code /chat/completions} POST —— 完整 SSE、发若干帧后<strong>干净结束但不发 [DONE]</strong>
 *       （模拟上游中途断流）、发首帧后停顿再补「迟到片段」（模拟取消后迟到包）；</li>
 *   <li>捕获每次 {@code /chat/completions} 的<strong>真实请求体</strong>，供 AC-MEM-005 直接断言
 *       记忆内容是否出现在外发 payload 中。</li>
 * </ul>
 */
public final class FakeOpenAiServer implements AutoCloseable {

    /** /models 的行为。 */
    public enum ModelsMode { OK, AUTH_401, RATE_429, TIMEOUT }
    /** /chat/completions 的行为。 */
    public enum ChatMode {
        COMPLETE,
        DROP_MID_STREAM,
        LATE_AFTER_CANCEL,
        /** 按 OpenAI 流式协议返回一个 kb.create_note 工具调用（用于真实模型规划链路）。 */
        TOOL_CALL,
        /** 返回 HTTP 500，用于验证调用失败时不会静默回退 Mock。 */
        FAIL_500
    }

    private final HttpServer server;
    private final List<String> chatRequestBodies = new CopyOnWriteArrayList<>();

    private volatile ModelsMode modelsMode = ModelsMode.OK;
    private volatile ChatMode chatMode = ChatMode.COMPLETE;
    private volatile long modelsSleepMs = 0L;
    private volatile long lateDelayMs = 1200L;

    public FakeOpenAiServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("无法启动假 OpenAI 服务", e);
        }
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/models", this::handleModels);
        server.createContext("/chat/completions", this::handleChat);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    public void setModelsMode(ModelsMode mode) {
        this.modelsMode = mode;
    }

    public void setModelsMode(ModelsMode mode, long sleepMs) {
        this.modelsMode = mode;
        this.modelsSleepMs = sleepMs;
    }

    public void setChatMode(ChatMode mode) {
        this.chatMode = mode;
    }

    public void setLateDelayMs(long ms) {
        this.lateDelayMs = ms;
    }

    public List<String> chatRequestBodies() {
        return new ArrayList<>(chatRequestBodies);
    }

    public String lastChatRequestBodiesJoined() {
        return String.join("\n---\n", chatRequestBodies);
    }

    /** 清空已捕获的请求体（多轮请求断言时用）。 */
    public void clearCaptured() {
        chatRequestBodies.clear();
    }

    // ------------------------------------------------------------------
    // handlers
    // ------------------------------------------------------------------

    private void handleModels(HttpExchange exchange) throws IOException {
        try {
            ModelsMode mode = modelsMode;
            if (mode == ModelsMode.TIMEOUT) {
                try {
                    Thread.sleep(Math.max(modelsSleepMs, 2500L));
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                writeJson(exchange, 200, "{\"object\":\"list\",\"data\":[]}");
                return;
            }
            switch (mode) {
                case AUTH_401 -> writeJson(exchange, 401,
                        "{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}");
                case RATE_429 -> writeJson(exchange, 429,
                        "{\"error\":{\"type\":\"rate_limit_error\",\"code\":\"rate_limit_exceeded\"}}");
                default -> writeJson(exchange, 200, "{\"object\":\"list\",\"data\":[{\"id\":\"fake-model\"}]}");
            }
        } finally {
            exchange.close();
        }
    }

    private void handleChat(HttpExchange exchange) throws IOException {
        String body = readAll(exchange.getRequestBody());
        chatRequestBodies.add(body);
        ChatMode mode = chatMode;
        try {
            if (mode == ChatMode.FAIL_500) {
                writeJson(exchange, 500, "{\"error\":{\"message\":\"upstream boom\"}}");
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.getResponseHeaders().add("Cache-Control", "no-cache");
            switch (mode) {
                case COMPLETE -> streamComplete(exchange);
                case DROP_MID_STREAM -> streamDropMidStream(exchange);
                case LATE_AFTER_CANCEL -> streamLateAfterCancel(exchange);
                case TOOL_CALL -> streamToolCall(exchange);
                default -> throw new IllegalStateException("unexpected chat mode " + mode);
            }
        } finally {
            exchange.close();
        }
    }

    private void streamComplete(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        writeChunk(out, "data: " + deltaFrame("你好，") + "\n\n");
        writeChunk(out, "data: " + deltaFrame("我是本地假模型。") + "\n\n");
        writeChunk(out, "data: " + finishFrame("stop") + "\n\n");
        writeChunk(out, "data: " + usageFrame(23, 17) + "\n\n");
        writeChunk(out, "data: [DONE]\n\n");
        out.flush();
    }

    /** 发两帧增量后「干净地」结束响应，但**不发送 [DONE]**，模拟上游中途断流。 */
    private void streamDropMidStream(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        writeChunk(out, "data: " + deltaFrame("这是断网前已经生成的") + "\n\n");
        writeChunk(out, "data: " + deltaFrame("半段文本。") + "\n\n");
        out.flush();
        // 正常返回 → 关闭响应体：对客户端而言是 clean EOF，但没有 [DONE] 完成标记
    }

    /** 发首帧，停顿，再发一段「迟到片段」，最后才发 [DONE]；用于取消后迟到包测试。 */
    private void streamLateAfterCancel(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        writeChunk(out, "data: " + deltaFrame("首段-取消前") + "\n\n");
        out.flush();
        try {
            Thread.sleep(lateDelayMs);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        writeChunk(out, "data: " + deltaFrame("迟到片段-不应追加") + "\n\n");
        writeChunk(out, "data: " + finishFrame("stop") + "\n\n");
        writeChunk(out, "data: [DONE]\n\n");
        out.flush();
    }

    /**
     * 按 OpenAI 流式协议分段返回一个 kb.create_note 工具调用：
     * 第一帧给 id/name 与半个 arguments，第二帧只给剩余 arguments，最后一帧 finish_reason=tool_calls。
     * 这样能验证客户端确实按 index 累积参数片段，而不是只读第一帧。
     */
    private void streamToolCall(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        writeChunk(out, "data: {\"id\":\"chatcmpl-fake\",\"object\":\"chat.completion.chunk\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{"
                + "\"index\":0,\"id\":\"call_fake_1\",\"type\":\"function\","
                + "\"function\":{\"name\":\"kb.create_note\",\"arguments\":\"{\\\"title\\\":\\\"\"}}]},"
                + "\"finish_reason\":null}]}\n\n");
        writeChunk(out, "data: {\"id\":\"chatcmpl-fake\",\"object\":\"chat.completion.chunk\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{"
                + "\"index\":0,\"function\":{\"arguments\":\"真实模型笔记\\\",\\\"content\\\":\\\"由本地假模型生成\\\"}\"}}]},"
                + "\"finish_reason\":null}]}\n\n");
        writeChunk(out, "data: " + finishFrame("tool_calls") + "\n\n");
        writeChunk(out, "data: [DONE]\n\n");
        out.flush();
    }

    // ------------------------------------------------------------------
    // SSE 帧工具
    // ------------------------------------------------------------------

    private static String deltaFrame(String text) {
        return "{\"id\":\"chatcmpl-fake\",\"object\":\"chat.completion.chunk\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"content\":\"" + escape(text) + "\"}}]}";
    }

    private static String finishFrame(String reason) {
        return "{\"id\":\"chatcmpl-fake\",\"object\":\"chat.completion.chunk\","
                + "\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}";
    }

    private static String usageFrame(long prompt, long completion) {
        return "{\"id\":\"chatcmpl-fake\",\"object\":\"chat.completion.chunk\",\"choices\":[],"
                + "\"usage\":{\"prompt_tokens\":" + prompt + ",\"completion_tokens\":" + completion + "}}";
    }

    private static void writeChunk(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
