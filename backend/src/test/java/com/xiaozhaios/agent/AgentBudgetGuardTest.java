package com.xiaozhaios.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.budget.AgentBudgetCheck;
import com.xiaozhaios.agent.budget.AgentBudgetGuard;
import com.xiaozhaios.agent.budget.AgentBudgetPolicy;
import com.xiaozhaios.agent.budget.AgentLoopDetector;
import com.xiaozhaios.agent.budget.AgentUsage;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.entity.AgentStep;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AC-AGENT-004 执行预算：纯单元测试（不启动 Spring、不连数据库）。
 *
 * <p>覆盖预算判定的全部六个原因码、配置解析与回退、以及「同工具同参数连续重复」的死循环检测。
 * 运行时「是否真的拦住派发」由 {@link AgentRuntimeBudgetTest} 用 Mockito 验证。</p>
 */
class AgentBudgetGuardTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 12, 0, 0);

    private static AgentBudgetPolicy policy(int maxSteps, int maxModelCalls, int timeoutSec) {
        return new AgentBudgetPolicy(maxSteps, maxModelCalls, timeoutSec, null, "USD",
                50, 3, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private static AgentUsage usage(int steps, int modelCalls, long toolCalls,
                                    long prompt, long completion, BigDecimal cost, int repeat) {
        return new AgentUsage(steps, modelCalls, toolCalls, prompt, completion, cost, repeat);
    }

    @Test
    @DisplayName("预算未耗尽：放行，且快照里带齐 used/max 字段供前端展示")
    void allowsWhenWithinBudget() {
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(policy(10, 20, 300),
                usage(1, 1, 1, 100, 50, BigDecimal.ZERO, 1),
                NOW.minusSeconds(10), NOW);

        assertFalse(check.exceeded());
        assertNull(check.reasonCode());
        assertEquals(1, check.usageSnapshot().get("usedSteps"));
        assertEquals(10, check.usageSnapshot().get("maxSteps"));
        assertEquals(1, check.usageSnapshot().get("usedModelCalls"));
        assertEquals(20, check.usageSnapshot().get("maxModelCalls"));
        assertEquals(100L, check.usageSnapshot().get("promptTokens"));
    }

    @Test
    @DisplayName("第 1 项：used_steps 达到 budget_max_steps → BUDGET_STEPS_EXCEEDED")
    void stopsWhenStepsExhausted() {
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(policy(2, 20, 300),
                usage(2, 1, 2, 0, 0, BigDecimal.ZERO, 1),
                NOW.minusSeconds(5), NOW);
        assertTrue(check.exceeded());
        assertEquals(AgentBudgetGuard.BUDGET_STEPS_EXCEEDED, check.reasonCode());
    }

    @Test
    @DisplayName("第 2 项：used_model_calls 达到 budget_max_model_calls → BUDGET_MODEL_CALLS_EXCEEDED")
    void stopsWhenModelCallsExhausted() {
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(policy(10, 3, 300),
                usage(1, 3, 1, 0, 0, BigDecimal.ZERO, 1),
                NOW.minusSeconds(5), NOW);
        assertTrue(check.exceeded());
        assertEquals(AgentBudgetGuard.BUDGET_MODEL_CALLS_EXCEEDED, check.reasonCode());
    }

    @Test
    @DisplayName("第 3 项：started_at + budget_timeout_sec 到期 → BUDGET_TIMEOUT")
    void stopsWhenTimedOut() {
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(policy(10, 20, 60),
                usage(1, 1, 1, 0, 0, BigDecimal.ZERO, 1),
                NOW.minusSeconds(60), NOW);
        assertTrue(check.exceeded());
        assertEquals(AgentBudgetGuard.BUDGET_TIMEOUT, check.reasonCode());
    }

    @Test
    @DisplayName("第 5 项：累计费用达到 maxCost → BUDGET_COST_EXCEEDED")
    void stopsWhenCostExceeded() {
        AgentBudgetPolicy withCost = new AgentBudgetPolicy(10, 20, 300, new BigDecimal("0.50"),
                "CNY", 50, 3, BigDecimal.ZERO, BigDecimal.ZERO);
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(withCost,
                usage(1, 1, 1, 0, 0, new BigDecimal("0.50"), 1),
                NOW.minusSeconds(1), NOW);
        assertTrue(check.exceeded());
        assertEquals(AgentBudgetGuard.BUDGET_COST_EXCEEDED, check.reasonCode());
        assertEquals("CNY", check.usageSnapshot().get("currency"));
    }

    @Test
    @DisplayName("第 6 项：同工具同参数连续重复达到阈值 → LOOP_DETECTED")
    void stopsWhenLoopDetected() {
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(policy(10, 20, 300),
                usage(3, 1, 3, 0, 0, BigDecimal.ZERO, 3),
                NOW.minusSeconds(1), NOW);
        assertTrue(check.exceeded());
        assertEquals(AgentBudgetGuard.LOOP_DETECTED, check.reasonCode());
    }

    @Test
    @DisplayName("第 7 项：工具调用总数达到兜底上限 → BUDGET_TOOL_CALLS_EXCEEDED")
    void stopsWhenToolCallHardCapReached() {
        AgentBudgetCheck check = AgentBudgetGuard.evaluate(policy(10, 20, 300),
                usage(2, 1, 50, 0, 0, BigDecimal.ZERO, 1),
                NOW.minusSeconds(1), NOW);
        assertTrue(check.exceeded());
        assertEquals(AgentBudgetGuard.BUDGET_TOOL_CALLS_EXCEEDED, check.reasonCode());
    }

    @Test
    @DisplayName("配置解析：没有 allowed_scope 配置时用 schema 默认值 10/20/300")
    void policyFallsBackToSchemaDefaults() {
        AgentRun run = new AgentRun();
        run.setAgentRunId("agr_test");
        AgentBudgetPolicy parsed = AgentBudgetPolicy.from(run);

        assertEquals(10, parsed.maxSteps());
        assertEquals(20, parsed.maxModelCalls());
        assertEquals(300, parsed.timeoutSec());
        assertEquals(AgentBudgetPolicy.DEFAULT_LOOP_REPEAT_LIMIT, parsed.loopRepeatLimit());
        assertTrue(parsed.effectiveMaxToolCalls() >= AgentBudgetPolicy.TOOL_CALL_HARD_FLOOR);
    }

    @Test
    @DisplayName("配置解析：列值优先，cost/兜底/循环阈值从 allowed_scope_json.budget 读取")
    void policyReadsScopeBudgetAndColumnOverrides() {
        AgentRun run = new AgentRun();
        run.setAgentRunId("agr_test");
        run.setBudgetMaxSteps(2);
        run.setBudgetMaxModelCalls(4);
        run.setBudgetTimeoutSec(90);
        Map<String, Object> budget = new LinkedHashMap<>();
        budget.put("maxCost", "0.25");
        budget.put("costCurrency", "cny");
        budget.put("maxToolCalls", 7);
        budget.put("loopRepeatLimit", 2);
        budget.put("pricePer1kPrompt", "0.01");
        budget.put("pricePer1kCompletion", "0.02");
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("budget", budget);
        run.setAllowedScope(scope);

        AgentBudgetPolicy parsed = AgentBudgetPolicy.from(run);
        assertEquals(2, parsed.maxSteps());
        assertEquals(4, parsed.maxModelCalls());
        assertEquals(90, parsed.timeoutSec());
        assertEquals(new BigDecimal("0.25"), parsed.maxCost());
        assertEquals("CNY", parsed.costCurrency());
        assertEquals(7, parsed.effectiveMaxToolCalls());
        assertEquals(2, parsed.loopRepeatLimit());
        // 1000 prompt（0.01/1k = 0.01）+ 500 completion（0.02/1k = 0.01）= 0.02
        assertEquals(0, parsed.estimateCost(1000L, 500L).compareTo(new BigDecimal("0.02")));
    }

    @Test
    @DisplayName("配置解析：非法/非正预算不会被当成「无限制」，仍回落到安全默认值")
    void policyRejectsIllegalBudgetValues() {
        AgentRun run = new AgentRun();
        run.setAgentRunId("agr_test");
        run.setBudgetMaxSteps(0);
        run.setBudgetMaxModelCalls(-5);
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("budget", Map.of("maxSteps", -1, "timeoutSec", 0));
        run.setAllowedScope(scope);

        AgentBudgetPolicy parsed = AgentBudgetPolicy.from(run);
        assertEquals(AgentBudgetPolicy.DEFAULT_MAX_STEPS, parsed.maxSteps());
        assertEquals(AgentBudgetPolicy.DEFAULT_MAX_MODEL_CALLS, parsed.maxModelCalls());
        assertEquals(AgentBudgetPolicy.DEFAULT_TIMEOUT_SEC, parsed.timeoutSec());
    }

    @Test
    @DisplayName("死循环检测：同 toolKey + 同参数连续 3 次命中；参数不同则不算重复")
    void loopDetectorFindsConsecutiveIdenticalCalls() {
        ObjectMapper mapper = new ObjectMapper();

        List<AgentStep> identical = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            identical.add(step("stp_" + i, i, "kb.create_note", noteArgs("标题A")));
        }

        Map<String, Integer> counts = AgentLoopDetector.consecutiveRepeatCounts(mapper, identical);
        assertEquals(1, counts.get("stp_1"));
        assertEquals(2, counts.get("stp_2"));
        assertEquals(3, counts.get("stp_3"));
        assertEquals(4, counts.get("stp_4"));

        AgentStep looping = AgentLoopDetector.firstLoopingStep(mapper, identical, 3);
        assertNotNull(looping);
        assertEquals("stp_3", looping.getStepId());

        List<AgentStep> different = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            different.add(step("stp_" + i, i, "kb.create_note", noteArgs("标题" + i)));
        }
        assertNull(AgentLoopDetector.firstLoopingStep(mapper, different, 3));
    }

    @Test
    @DisplayName("死循环检测：SKIPPED/CANCELLED 不计入连续段（避免把跳过误判成循环）")
    void loopDetectorIgnoresSkippedSteps() {
        ObjectMapper mapper = new ObjectMapper();
        AgentStep first = step("stp_1", 1, "kb.create_note", noteArgs("A"));
        AgentStep skipped = step("stp_2", 2, "kb.create_note", noteArgs("A"));
        skipped.setStatus("SKIPPED");
        AgentStep third = step("stp_3", 3, "kb.create_note", noteArgs("A"));

        Map<String, Integer> counts = AgentLoopDetector.consecutiveRepeatCounts(
                mapper, List.of(first, skipped, third));
        assertEquals(1, counts.get("stp_1"));
        assertFalse(counts.containsKey("stp_2"));
        assertEquals(2, counts.get("stp_3"));
        assertNull(AgentLoopDetector.firstLoopingStep(mapper, List.of(first, skipped, third), 3));
    }

    @Test
    @DisplayName("工具方法：allowsAnotherStep 与 evaluate 口径一致")
    void helperMatchesGuardDecision() {
        AgentBudgetPolicy policy = policy(2, 20, 300);
        assertTrue(AgentBudgetGuard.allowsAnotherStep(policy, usage(1, 1, 1, 0, 0, BigDecimal.ZERO, 1)));
        assertFalse(AgentBudgetGuard.allowsAnotherStep(policy, usage(2, 1, 1, 0, 0, BigDecimal.ZERO, 1)));
    }

    private static AgentStep step(String id, int no, String toolKey, Map<String, Object> args) {
        AgentStep step = new AgentStep();
        step.setStepId(id);
        step.setPlanVersion(1);
        step.setStepNo(no);
        step.setStatus("PENDING");
        step.setToolKey(toolKey);
        step.setArgs(args);
        return step;
    }

    private static Map<String, Object> noteArgs(String title) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("kbId", "kbb_alice_default");
        args.put("title", title);
        args.put("contentMarkdown", "# 笔记\n\n正文");
        return args;
    }

    @SuppressWarnings("unused")
    private static LocalDateTime utc(int hour) {
        return LocalDateTime.of(2026, 1, 1, hour, 0, 0).atZone(ZoneOffset.UTC).toLocalDateTime();
    }
}