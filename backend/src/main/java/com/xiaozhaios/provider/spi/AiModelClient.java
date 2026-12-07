package com.xiaozhaios.provider.spi;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Unified SPI for AI Model Providers (Mock and OpenAI-compatible HTTPS direct adapters).
 */
public interface AiModelClient {

    boolean supports(ProviderEndpoint endpoint);

    ProbeResult probe(ProviderEndpoint endpoint);

    ChatCompletionResult streamChat(ProviderEndpoint endpoint,
                                    ChatRequest request,
                                    Consumer<StreamChunk> onChunk);

    record ProviderEndpoint(
            String providerId,
            String name,
            String baseUrl,
            String apiKeyPlaintext,
            String defaultModel,
            boolean mock
    ) {
    }

    record ChatMessageItem(
            String role,
            String content
    ) {
    }

    record ToolSpec(
            String toolKey,
            String description,
            Map<String, Object> inputSchema
    ) {
    }

    record ChatRequest(
            String model,
            List<ChatMessageItem> messages,
            List<ToolSpec> tools,
            boolean stream
    ) {
    }

    record ToolCallInvocation(
            String callId,
            String toolKey,
            String argumentsJson
    ) {
    }

    record StreamChunk(
            int index,
            String deltaText,
            ToolCallInvocation toolCall,
            boolean done,
            String finishReason
    ) {
    }

    record ChatCompletionResult(
            String fullText,
            List<ToolCallInvocation> toolCalls,
            Long promptTokens,
            Long completionTokens,
            boolean estimated,
            long firstTokenLatencyMs,
            long totalLatencyMs,
            String finishReason
    ) {
    }

    record ProbeResult(
            String status,
            long latencyMs,
            Map<String, String> capabilities
    ) {
    }
}
