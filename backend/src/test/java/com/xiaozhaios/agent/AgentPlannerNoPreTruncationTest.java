package com.xiaozhaios.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.budget.AgentBudgetExceededException;
import com.xiaozhaios.agent.budget.AgentBudgetGuard;
import com.xiaozhaios.agent.dto.PlanResult;
import com.xiaozhaios.agent.service.AgentPlanner;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.provider.spi.AiModelClient;
import com.xiaozhaios.provider.spi.DeterministicMockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AC-AGENT-004 根因回归：<b>规划器不得在规划期按 maxSteps 预截断计划</b>。
 *
 * <p>旧缺陷：{@code AgentPlanner.plan(..., maxSteps)} 保留前 maxSteps 步、静默丢弃其余，
 * 使运行时那段「超预算 → 剩余步骤 SKIPPED + task.budget_exceeded 事件 + 预算超限终态」
 * 的分支在 planSteps 注入路径下沦为死代码（第 3 步被吞、任务报成功）。</p>
 *
 * <p>修复后：规划器返回**模型给出的完整步骤清单**，maxSteps 的裁决集中到
 * {@code AgentRuntimeService}（由 {@code P0PartialVerifyIT#agent004StepBudget} 做端到端验证）。
 * 本类只钉死「规划器这一层不再截断」这一契约。</p>
 */
class AgentPlannerNoPreTruncationTest {

    private AgentPlanner planner;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<List<AiModelClient>> clientsProvider = mock(ObjectProvider.class);
        when(clientsProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        DeterministicMockProvider mockProvider = new DeterministicMockProvider(new ObjectMapper());
        ToolCatalogService toolCatalogService = mock(ToolCatalogService.class);
        ToolDefinitionView kbSearch = new ToolDefinitionView(
                "kb.search", "1.0.0", "kb", "LOW", "IDEMPOTENT", Map.of(), Map.of());
        when(toolCatalogService.listActiveDefinitions(anyString())).thenReturn(List.of(kbSearch));
        when(toolCatalogService.listActiveDefinitions()).thenReturn(List.of(kbSearch));
        com.xiaozhaios.provider.service.ProviderService providerService =
                mock(com.xiaozhaios.provider.service.ProviderService.class);
        com.xiaozhaios.provider.entity.AiProviderConfig mockConfig =
                new com.xiaozhaios.provider.entity.AiProviderConfig();
        mockConfig.setProviderId("prv_mock");
        mockConfig.setName("Deterministic Mock Provider");
        mockConfig.setBaseUrl(com.xiaozhaios.provider.service.ProviderService.MOCK_BASE_URL);
        mockConfig.setDefaultModel(com.xiaozhaios.provider.service.ProviderService.MOCK_DEFAULT_MODEL);
        mockConfig.setIsMock(true);
        AiModelClient.ProviderEndpoint mockEndpoint = new AiModelClient.ProviderEndpoint(
                "prv_mock", "Deterministic Mock Provider",
                com.xiaozhaios.provider.service.ProviderService.MOCK_BASE_URL, null,
                com.xiaozhaios.provider.service.ProviderService.MOCK_DEFAULT_MODEL, true);
        when(providerService.resolve(anyString(), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(new com.xiaozhaios.provider.service.ProviderService.ResolvedProvider(
                        mockConfig, mockProvider, mockEndpoint));
        planner = new AgentPlanner(clientsProvider, mockProvider, toolCatalogService,
                new ObjectMapper(), providerService);
    }

    @Test
    @DisplayName("剩余预算=2 但注入 3 步计划：规划器返回完整 3 步，不再预截断到 2 步")
    void planKeepsAllStepsEvenWhenExceedingMaxSteps() {
        Map<String, Object> scope = buildScope(3);

        PlanResult result = planner.plan("整理成笔记", "usr_alice", scope, 2);

        assertEquals(3, result.steps().size(),
                "规划器必须返回完整 3 步，不能再按 maxSteps=2 静默截断（回归 AC-AGENT-004 根因）");
        // 步骤编号保持连续 1..3
        assertEquals(1, result.steps().get(0).stepNo());
        assertEquals(2, result.steps().get(1).stepNo());
        assertEquals(3, result.steps().get(2).stepNo());
    }

    @Test
    @DisplayName("剩余预算=1 但注入 5 步计划：规划器同样返回完整 5 步（预算裁决交给运行时）")
    void planKeepsAllStepsForLargerPlan() {
        Map<String, Object> scope = buildScope(5);

        PlanResult result = planner.plan("整理成笔记", "usr_alice", scope, 1);

        assertEquals(5, result.steps().size(),
                "规划器不裁剪，返回完整 5 步");
    }

    @Test
    @DisplayName("剩余预算<=0：仍前置拒绝（异常语义保留，不弱化预算守卫）")
    void planRejectsWhenNoBudgetLeft() {
        Map<String, Object> scope = buildScope(3);

        AgentBudgetExceededException ex = assertThrows(AgentBudgetExceededException.class,
                () -> planner.plan("整理成笔记", "usr_alice", scope, 0));
        assertEquals(AgentBudgetGuard.BUDGET_STEPS_EXCEEDED, ex.getReasonCode());
    }

    /** 构造只带 planSteps（数字简写 = N 个 kb.search）的 allowedScope。 */
    private static Map<String, Object> buildScope(int stepCount) {
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("planSteps", stepCount);
        return scope;
    }
}
