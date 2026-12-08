package com.xiaozhaios.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.service.AgentPlanner;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.provider.service.ProviderService;
import com.xiaozhaios.provider.spi.AiModelClient;
import com.xiaozhaios.provider.spi.DeterministicMockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentPlannerProviderRoutingTest {

    private AgentPlanner planner;
    private AtomicReference<AiModelClient.ProviderEndpoint> usedEndpoint;
    private AtomicReference<AiModelClient.ChatRequest> usedRequest;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        usedEndpoint = new AtomicReference<>();
        usedRequest = new AtomicReference<>();
        AiModelClient client = new AiModelClient() {
            @Override
            public boolean supports(ProviderEndpoint endpoint) {
                return true;
            }

            @Override
            public ProbeResult probe(ProviderEndpoint endpoint) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ChatCompletionResult streamChat(ProviderEndpoint endpoint, ChatRequest request,
                                                   java.util.function.Consumer<StreamChunk> onChunk) {
                usedEndpoint.set(endpoint);
                usedRequest.set(request);
                return new ChatCompletionResult("planned", List.of(), 10L, 5L,
                        false, 1L, 2L, "stop");
            }
        };
        ObjectProvider<List<AiModelClient>> clientsProvider = mock(ObjectProvider.class);
        when(clientsProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(client));
        ToolCatalogService catalog = mock(ToolCatalogService.class);
        ToolDefinitionView search = new ToolDefinitionView(
                "kb.search", "1.0.0", "kb", "LOW", "IDEMPOTENT", Map.of(), Map.of());
        when(catalog.listActiveDefinitions(anyString())).thenReturn(List.of(search));
        when(catalog.listActiveDefinitions()).thenReturn(List.of(search));
        ProviderService providerService = mock(ProviderService.class);
        com.xiaozhaios.provider.entity.AiProviderConfig config =
                new com.xiaozhaios.provider.entity.AiProviderConfig();
        config.setProviderId("prv_local");
        config.setName("Local Model");
        config.setBaseUrl("http://127.0.0.1:8765/v1");
        config.setDefaultModel("local-model");
        config.setIsMock(false);
        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                "prv_local", "Local Model", "http://127.0.0.1:8765/v1", "test-key", "local-model", false);
        when(providerService.resolve("usr_personal", "prv_local"))
                .thenReturn(new ProviderService.ResolvedProvider(config, client, endpoint));
        planner = new AgentPlanner(clientsProvider,
                new DeterministicMockProvider(new ObjectMapper()), catalog, new ObjectMapper(),
                providerService);
    }

    @Test
    @DisplayName("Agent 规划请求必须路由到任务选定的供应商端点与模型")
    void planUsesSelectedProviderAndModel() {
        Map<String, Object> scope = Map.of("providerId", "prv_local", "model", "local-model");

        planner.plan("查询知识库", "usr_personal", scope, 4);

        assertNotNull(usedEndpoint.get());
        assertEquals("prv_local", usedEndpoint.get().providerId());
        assertEquals("http://127.0.0.1:8765/v1", usedEndpoint.get().baseUrl());
        assertEquals("local-model", usedEndpoint.get().defaultModel());
        assertEquals("local-model", usedRequest.get().model());
    }
}
