package com.xiaozhaios.agent.budget;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 某个 Agent 执行实例的累计用量快照（AC-AGENT-004）。
 *
 * <p>{@code steps / modelCalls} 来自 {@code agent_run.used_steps / used_model_calls}
 * （DB 列，重启后天然恢复）；{@code toolCalls} 来自 {@code tool_invocation_attempt} 实际派发次数
 * （用于「无限循环总调用兜底」）；{@code prompt/completion tokens 与 cost} 来自
 * {@code allowed_scope_json.budgetUsage} 的累计镜像（同时每次调用都会落一条
 * {@code ai_model_usage} 明细）。</p>
 */
public record AgentUsage(
        int steps,
        int modelCalls,
        long toolCalls,
        long promptTokens,
        long completionTokens,
        BigDecimal cost,
        int consecutiveRepeat
) {

    public AgentUsage {
        if (cost == null) {
            cost = BigDecimal.ZERO;
        }
    }

    public static AgentUsage initial() {
        return new AgentUsage(0, 0, 0L, 0L, 0L, BigDecimal.ZERO, 0);
    }

    /** 事件/审计里用的可读快照。 */
    public Map<String, Object> toSnapshot(AgentBudgetPolicy policy) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("usedSteps", steps);
        snapshot.put("maxSteps", policy.maxSteps());
        snapshot.put("usedModelCalls", modelCalls);
        snapshot.put("maxModelCalls", policy.maxModelCalls());
        snapshot.put("usedToolCalls", toolCalls);
        snapshot.put("maxToolCalls", policy.effectiveMaxToolCalls());
        snapshot.put("promptTokens", promptTokens);
        snapshot.put("completionTokens", completionTokens);
        snapshot.put("cost", cost);
        snapshot.put("currency", policy.costCurrency());
        snapshot.put("maxCost", policy.maxCost());
        snapshot.put("consecutiveRepeat", consecutiveRepeat);
        snapshot.put("loopRepeatLimit", policy.loopRepeatLimit());
        snapshot.put("timeoutSec", policy.timeoutSec());
        return snapshot;
    }
}
