package com.xiaozhaios.agent.budget;

import java.time.LocalDateTime;

/**
 * 预算判定器（纯函数、无 IO）。
 *
 * <p><b>这是 AC-AGENT-004「超预算安全终止」的唯一判定口径。</b>
 * 调用方（{@code AgentRuntimeService}）必须在<b>每一次</b>派发模型请求或工具请求之前调用它，
 * 一旦 {@link AgentBudgetCheck#exceeded()} 为真就立刻终止，<b>不得</b>再调用
 * {@code planner.plan(...)} 或 {@code toolExecutor.execute(...)}。</p>
 *
 * <p>判定顺序固定为：超时 → 步数 → 模型调用数 → 工具调用总数 → 费用 → 循环重复。
 * 顺序只影响「先报哪个原因」，不影响「是否终止」。</p>
 */
public final class AgentBudgetGuard {

    public static final String BUDGET_STEPS_EXCEEDED = "BUDGET_STEPS_EXCEEDED";
    public static final String BUDGET_MODEL_CALLS_EXCEEDED = "BUDGET_MODEL_CALLS_EXCEEDED";
    public static final String BUDGET_TOOL_CALLS_EXCEEDED = "BUDGET_TOOL_CALLS_EXCEEDED";
    public static final String BUDGET_TIMEOUT = "BUDGET_TIMEOUT";
    public static final String BUDGET_COST_EXCEEDED = "BUDGET_COST_EXCEEDED";
    public static final String LOOP_DETECTED = "LOOP_DETECTED";

    private AgentBudgetGuard() {
    }

    /**
     * 全量预算判定。
     *
     * @param startedAt 执行开始时间（{@code agent_run.started_at}，未开始时可传 {@code null}）
     * @param now       当前时间（UTC）
     */
    public static AgentBudgetCheck evaluate(AgentBudgetPolicy policy,
                                            AgentUsage usage,
                                            LocalDateTime startedAt,
                                            LocalDateTime now) {
        var snapshot = usage.toSnapshot(policy);

        // 1) 最大执行时间：started_at + budget_timeout_sec
        if (startedAt != null && policy.timeoutSec() > 0) {
            LocalDateTime deadline = startedAt.plusSeconds(policy.timeoutSec());
            if (!now.isBefore(deadline)) {
                return AgentBudgetCheck.exceeded(BUDGET_TIMEOUT,
                        "执行已超过预算 " + policy.timeoutSec() + " 秒（截止 " + deadline + "），安全终止",
                        snapshot);
            }
        }

        // 2) 最大执行步数
        if (usage.steps() >= policy.maxSteps()) {
            return AgentBudgetCheck.exceeded(BUDGET_STEPS_EXCEEDED,
                    "已执行步骤 " + usage.steps() + " 达到预算上限 " + policy.maxSteps() + "，停止派发",
                    snapshot);
        }

        // 3) 最大模型调用次数
        if (usage.modelCalls() >= policy.maxModelCalls()) {
            return AgentBudgetCheck.exceeded(BUDGET_MODEL_CALLS_EXCEEDED,
                    "已调用模型 " + usage.modelCalls() + " 次，达到预算上限 " + policy.maxModelCalls()
                            + "，停止派发",
                    snapshot);
        }

        // 4) 工具调用总上限（无限循环兜底）
        if (usage.toolCalls() >= policy.effectiveMaxToolCalls()) {
            return AgentBudgetCheck.exceeded(BUDGET_TOOL_CALLS_EXCEEDED,
                    "已发起工具调用 " + usage.toolCalls() + " 次，达到总上限 "
                            + policy.effectiveMaxToolCalls() + "，判定为异常循环并终止",
                    snapshot);
        }

        // 5) 费用预算（未配置 maxCost 时不受限）
        if (policy.maxCost() != null && usage.cost().compareTo(policy.maxCost()) >= 0) {
            return AgentBudgetCheck.exceeded(BUDGET_COST_EXCEEDED,
                    "累计费用 " + usage.cost().toPlainString() + " " + policy.costCurrency()
                            + " 已达到预算上限 " + policy.maxCost().toPlainString() + "，停止派发",
                    snapshot);
        }

        // 6) 重复工具调用（死循环）
        if (policy.loopRepeatLimit() > 0 && usage.consecutiveRepeat() >= policy.loopRepeatLimit()) {
            return AgentBudgetCheck.exceeded(LOOP_DETECTED,
                    "同一工具与同一参数已连续重复 " + usage.consecutiveRepeat() + " 次（阈值 "
                            + policy.loopRepeatLimit() + "），判定为死循环并终止",
                    snapshot);
        }

        return AgentBudgetCheck.ok(snapshot);
    }

    /**
     * 仅供测试/工具方法：判断给定用量是否仍允许再派发一步。
     */
    public static boolean allowsAnotherStep(AgentBudgetPolicy policy, AgentUsage usage) {
        return usage.steps() < policy.maxSteps()
                && usage.modelCalls() < policy.maxModelCalls()
                && usage.toolCalls() < policy.effectiveMaxToolCalls()
                && (policy.loopRepeatLimit() <= 0 || usage.consecutiveRepeat() < policy.loopRepeatLimit());
    }
}
