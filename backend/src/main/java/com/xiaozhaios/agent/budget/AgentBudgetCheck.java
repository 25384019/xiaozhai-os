package com.xiaozhaios.agent.budget;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次预算判定的结论。
 *
 * <p>{@code reasonCode} 是对外可解释的终止原因码（写入
 * {@code agent_run.terminal_reason} 与 {@code task_run.error_code}）：</p>
 * <ul>
 *   <li>{@code BUDGET_STEPS_EXCEEDED} —— 最大执行步数耗尽</li>
 *   <li>{@code BUDGET_MODEL_CALLS_EXCEEDED} —— 最大模型调用次数耗尽</li>
 *   <li>{@code BUDGET_TOOL_CALLS_EXCEEDED} —— 工具调用总上限（无限循环兜底）</li>
 *   <li>{@code BUDGET_TIMEOUT} —— 超过最大执行时间</li>
 *   <li>{@code BUDGET_COST_EXCEEDED} —— 超过费用预算</li>
 *   <li>{@code LOOP_DETECTED} —— 同 toolKey + 同参数连续重复，判定死循环</li>
 * </ul>
 */
public record AgentBudgetCheck(
        boolean exceeded,
        String reasonCode,
        String message,
        Map<String, Object> usageSnapshot
) {

    public AgentBudgetCheck {
        // 注意：快照里 maxCost 等字段允许为 null（未配置费用预算），
        // 因此**不能**用 Map.copyOf（它会拒绝 null 值并抛 NPE），这里改用不可变包装。
        usageSnapshot = usageSnapshot == null ? Map.of() : Collections.unmodifiableMap(usageSnapshot);
    }

    public static AgentBudgetCheck ok(Map<String, Object> usageSnapshot) {
        return new AgentBudgetCheck(false, null, null, usageSnapshot);
    }

    public static AgentBudgetCheck exceeded(String reasonCode, String message,
                                            Map<String, Object> usageSnapshot) {
        return new AgentBudgetCheck(true, reasonCode, message, usageSnapshot);
    }

    /** 便于事件载荷序列化（LinkedHashMap 保证字段顺序稳定，便于前端展示）。 */
    public Map<String, Object> toEventPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reasonCode", reasonCode);
        payload.put("message", message);
        payload.put("usage", usageSnapshot);
        return payload;
    }
}
