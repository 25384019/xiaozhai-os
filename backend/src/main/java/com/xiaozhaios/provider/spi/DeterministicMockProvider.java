package com.xiaozhaios.provider.spi;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Built-in deterministic mock provider for zero-cost offline development and automated acceptance testing.
 *
 * Supported prompt directives:
 * - [FAULT:401]              -> Throws BizException(PROVIDER_AUTH_FAILED)
 * - [FAULT:429]              -> Throws BizException(PROVIDER_RATE_LIMITED)
 * - [FAULT:TIMEOUT]          -> Throws BizException(PROVIDER_TIMEOUT)
 * - [FAULT:DROP]             -> Emits partial chunks, then throws BizException(PROVIDER_STREAM_INTERRUPTED)
 * - [TOOL:kb.create_note] / "写一篇笔记" / "创建笔记" -> Emits deterministic kb.create_note tool call
 */
@Component
public class DeterministicMockProvider implements AiModelClient {

    private final ObjectMapper objectMapper;

    public DeterministicMockProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(ProviderEndpoint endpoint) {
        return endpoint != null && (endpoint.mock()
                || (endpoint.baseUrl() != null && endpoint.baseUrl().startsWith("mock://")));
    }

    @Override
    public ProbeResult probe(ProviderEndpoint endpoint) {
        Map<String, String> caps = new LinkedHashMap<>();
        caps.put("streaming", "VERIFIED");
        caps.put("tools", "VERIFIED");
        caps.put("vision", "UNSUPPORTED");
        return new ProbeResult("AVAILABLE", 12L, caps);
    }

    @Override
    public ChatCompletionResult streamChat(ProviderEndpoint endpoint,
                                           ChatRequest request,
                                           Consumer<StreamChunk> onChunk) {
        long startNs = System.nanoTime();
        String lastUserPrompt = extractLastUserPrompt(request);

        // 1. Fault injection directives
        if (lastUserPrompt.contains("[FAULT:401]")) {
            throw new BizException(ErrorCode.PROVIDER_AUTH_FAILED, "Mock 模拟 401 鉴权失败");
        }
        if (lastUserPrompt.contains("[FAULT:429]")) {
            throw new BizException(ErrorCode.PROVIDER_RATE_LIMITED, "Mock 模拟 429 速率限制", 15, "请稍后重试或切换模型", null);
        }
        if (lastUserPrompt.contains("[FAULT:TIMEOUT]")) {
            throw new BizException(ErrorCode.PROVIDER_TIMEOUT, "Mock 模拟上游模型响应超时");
        }
        if (lastUserPrompt.contains("[FAULT:DROP]")) {
            String[] partial = {"[Mock 流式开始] ", "正在生成内容，", "即将触发断流..."};
            for (int i = 0; i < partial.length; i++) {
                emit(onChunk, new StreamChunk(i, partial[i], null, false, null));
            }
            throw new BizException(ErrorCode.PROVIDER_STREAM_INTERRUPTED, "Mock 模拟流式传输中途断开");
        }

        // 2. Deterministic tool call simulation (kb.create_note)
        if (shouldInvokeCreateNoteTool(lastUserPrompt)) {
            List<ToolCallInvocation> calls = new ArrayList<>();
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("kbId", "kbb_alice_default");
            args.put("title", "Mock Agent 自动生成笔记");
            args.put("contentMarkdown", "# 自动笔记\n\n根据您的请求生成：\n\n> " + lastUserPrompt);
            String argsJson;
            try {
                argsJson = objectMapper.writeValueAsString(args);
            } catch (Exception e) {
                argsJson = "{\"kbId\":\"kbb_alice_default\",\"title\":\"Mock Note\",\"contentMarkdown\":\"content\"}";
            }
            ToolCallInvocation call = new ToolCallInvocation("call_mock_kb_create_1", "kb.create_note", argsJson);
            calls.add(call);

            String preface = "我已为您规划调用知识库工具 `kb.create_note` 写入新笔记。";
            emit(onChunk, new StreamChunk(0, preface, null, false, null));
            emit(onChunk, new StreamChunk(1, "", call, true, "tool_calls"));

            long elapsedMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            return new ChatCompletionResult(preface, calls, 32L, 28L, true, 5L, elapsedMs, "tool_calls");
        }

        // 3. Normal deterministic segmented streaming output
        String modelLabel = request.model() != null ? request.model() : endpoint.defaultModel();
        List<String> segments = List.of(
                "【XiaoZhaiOS Mock 回复】",
                "已收到您的问题：",
                "「" + truncate(lastUserPrompt, 80) + "」。\n",
                "当前模型：`", modelLabel, "`。\n",
                "这是确定性流式分段输出，可用于验证前端 fetch SSE 渲染与断线重放。"
        );

        StringBuilder full = new StringBuilder();
        long firstTokenMs = 0L;
        for (int i = 0; i < segments.size(); i++) {
            String seg = segments.get(i);
            full.append(seg);
            if (i == 0) {
                firstTokenMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            }
            emit(onChunk, new StreamChunk(i, seg, null, false, null));
        }
        emit(onChunk, new StreamChunk(segments.size(), "", null, true, "stop"));

        long totalMs = Math.max(firstTokenMs, (System.nanoTime() - startNs) / 1_000_000L);
        long promptTokens = Math.max(1L, lastUserPrompt.length() / 2L);
        long completionTokens = Math.max(1L, full.length() / 2L);
        return new ChatCompletionResult(full.toString(), List.of(), promptTokens, completionTokens, true, firstTokenMs, totalMs, "stop");
    }

    private static boolean shouldInvokeCreateNoteTool(String prompt) {
        return prompt.contains("[TOOL:kb.create_note]")
                || prompt.contains("写一篇笔记")
                || prompt.contains("创建笔记");
    }

    private static String extractLastUserPrompt(ChatRequest request) {
        if (request == null || request.messages() == null || request.messages().isEmpty()) {
            return "";
        }
        for (int i = request.messages().size() - 1; i >= 0; i--) {
            ChatMessageItem item = request.messages().get(i);
            if ("user".equalsIgnoreCase(item.role()) && item.content() != null) {
                return item.content();
            }
        }
        ChatMessageItem last = request.messages().get(request.messages().size() - 1);
        return last.content() != null ? last.content() : "";
    }

    private static String truncate(String s, int maxLen) {
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }

    private static void emit(Consumer<StreamChunk> onChunk, StreamChunk chunk) {
        if (onChunk != null) {
            onChunk.accept(chunk);
        }
    }
}
