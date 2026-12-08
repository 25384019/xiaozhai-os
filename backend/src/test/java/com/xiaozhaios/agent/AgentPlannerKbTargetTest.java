package com.xiaozhaios.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.dto.PlanResult;
import com.xiaozhaios.agent.service.AgentPlanner;
import com.xiaozhaios.agent.tool.ToolArgumentValidator;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.provider.entity.AiProviderConfig;
import com.xiaozhaios.provider.service.ProviderService;
import com.xiaozhaios.provider.spi.AiModelClient;
import com.xiaozhaios.provider.spi.DeterministicMockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentPlannerKbTargetTest {

    private static final String GOAL = "整理本周学习笔记并写入知识库";
    private static final Map<String, Object> CREATE_NOTE_SCHEMA = Map.of(
            "type", "object",
            "required", List.of("kbId", "title", "contentMarkdown"),
            "properties", Map.of(
                    "kbId", Map.of("type", "string"),
                    "title", Map.of("type", "string"),
                    "contentMarkdown", Map.of("type", "string")));

    private AgentPlanner planner;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<List<AiModelClient>> clientsProvider = mock(ObjectProvider.class);
        when(clientsProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        DeterministicMockProvider mockProvider = new DeterministicMockProvider(new ObjectMapper());
        ToolCatalogService catalog = mock(ToolCatalogService.class);
        ToolDefinitionView createNote = new ToolDefinitionView(
                "kb.create_note", "1.0.0", "kb", "MEDIUM", "NON_IDEMPOTENT",
                CREATE_NOTE_SCHEMA, Map.of());
        ToolDefinitionView search = new ToolDefinitionView(
                "kb.search", "1.0.0", "kb", "LOW", "IDEMPOTENT", Map.of(), Map.of());
        List<ToolDefinitionView> definitions = List.of(createNote, search);
        when(catalog.listActiveDefinitions(anyString())).thenReturn(definitions);
        when(catalog.listActiveDefinitions()).thenReturn(definitions);

        ProviderService providerService = mock(ProviderService.class);
        AiProviderConfig config = new AiProviderConfig();
        config.setProviderId("prv_mock");
        config.setName("Deterministic Mock Provider");
        config.setBaseUrl(ProviderService.MOCK_BASE_URL);
        config.setDefaultModel(ProviderService.MOCK_DEFAULT_MODEL);
        config.setIsMock(true);
        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                "prv_mock", "Deterministic Mock Provider", ProviderService.MOCK_BASE_URL,
                null, ProviderService.MOCK_DEFAULT_MODEL, true);
        when(providerService.resolve(anyString(), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(new ProviderService.ResolvedProvider(config, mockProvider, endpoint));

        planner = new AgentPlanner(clientsProvider, mockProvider, catalog, new ObjectMapper(), providerService);
    }

    @Test
    @DisplayName("限定了唯一目标知识库时，确定性 kb.create_note 携带该 kbId 并满足工具 schema")
    void plannedNoteUsesExplicitTaskKnowledgeBase() {
        PlanResult result = planner.plan(GOAL, "usr_alice", Map.of("kbIds", List.of("kb_target_123")), 10);

        Map<String, Object> args = result.steps().get(0).args();
        assertEquals("kb_target_123", args.get("kbId"));
        assertDoesNotThrow(() -> ToolArgumentValidator.validate("kb.create_note", CREATE_NOTE_SCHEMA, args));
    }

    @Test
    @DisplayName("没有目标知识库时，不伪造 kbId 并给出明确诊断")
    void missingTargetKnowledgeBaseHasExplicitDiagnostic() {
        assertMissingTargetDiagnostic(Map.of("kbIds", List.of()));
        assertMissingTargetDiagnostic(Map.of());
    }

    @Test
    @DisplayName("多个可访问知识库不是唯一目标，规划必须要求明确目标")
    void multipleKnowledgeBasesAreNotGuessed() {
        assertMissingTargetDiagnostic(Map.of("kbIds", List.of("kb_first", "kb_second")));
    }

    private void assertMissingTargetDiagnostic(Map<String, Object> scope) {
        BizException ex = assertThrows(BizException.class,
                () -> planner.plan(GOAL, "usr_alice", scope, 10));

        assertTrue(ex.getMessage().contains("目标知识库"), ex.getMessage());
        assertTrue(ex.getMessage().contains("kbId"), ex.getMessage());
    }
}
