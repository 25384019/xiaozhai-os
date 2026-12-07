package com.xiaozhaios.agent.budget;

import com.xiaozhaios.agent.entity.AgentRun;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Agent 执行预算策略（AC-AGENT-004）。
 *
 * <p>数据来源与优先级：</p>
 * <ol>
 *   <li>{@code agent_run.budget_max_steps / budget_max_model_calls / budget_timeout_sec} —— 结构化列，
 *       由任务创建方（{@code POST /tasks/runs}）写入，非空即以此为准；</li>
 *   <li>{@code agent_run.allowed_scope_json.budget} —— 同一份预算的 JSON 镜像，额外承载
 *       {@code maxCost / costCurrency / maxToolCalls / loopRepeatLimit / pricePer1k*} 等
 *       「表结构里没有列」的可配置项（见 {@code sql/schema.sql} 的 allowed_scope_json 注释：
 *       该列用于「允许访问的资源范围 + 模型覆盖信息」，属可扩展 JSON）；</li>
 *   <li>常量默认值。</li>
 * </ol>
 *
 * <p>本类不做任何 IO，纯数据；预算判定的全部语义在 {@link AgentBudgetGuard}。</p>
 */
public record AgentBudgetPolicy(
        int maxSteps,
        int maxModelCalls,
        int timeoutSec,
        BigDecimal maxCost,
        String costCurrency,
        int maxToolCalls,
        int loopRepeatLimit,
        BigDecimal pricePer1kPrompt,
        BigDecimal pricePer1kCompletion
) {

    /** 与 schema 默认值保持一致。 */
    public static final int DEFAULT_MAX_STEPS = 10;
    public static final int DEFAULT_MAX_MODEL_CALLS = 20;
    public static final int DEFAULT_TIMEOUT_SEC = 300;

    /** 同一 toolKey + 同参数指纹连续重复达到该次数即判定循环。 */
    public static final int DEFAULT_LOOP_REPEAT_LIMIT = 3;

    /** 总工具调用兜底下限：即使预算配置异常，也不允许无限派发。 */
    public static final int TOOL_CALL_HARD_FLOOR = 50;

    public static final String SCOPE_BUDGET_KEY = "budget";
    public static final String SCOPE_USAGE_KEY = "budgetUsage";
    public static final String DEFAULT_CURRENCY = "USD";

    // 用量表中的键名（allowed_scope_json.budgetUsage）
    public static final String USAGE_STEPS = "steps";
    public static final String USAGE_MODEL_CALLS = "modelCalls";
    public static final String USAGE_TOOL_CALLS = "toolCalls";
    public static final String USAGE_PROMPT_TOKENS = "promptTokens";
    public static final String USAGE_COMPLETION_TOKENS = "completionTokens";
    public static final String USAGE_COST = "cost";
    public static final String USAGE_CURRENCY = "costCurrency";

    /**
     * 从执行实例解析预算。任何字段缺失/非法都回退到安全默认值，绝不因为配置脏而放开预算。
     */
    public static AgentBudgetPolicy from(AgentRun run) {
        Map<String, Object> scope = run.getAllowedScope() == null ? Map.of() : run.getAllowedScope();
        Map<String, Object> cfg = asMap(scope.get(SCOPE_BUDGET_KEY));

        int maxSteps = firstPositive(
                run.getBudgetMaxSteps(), intValue(cfg.get("maxSteps")), DEFAULT_MAX_STEPS);
        int maxModelCalls = firstPositive(
                run.getBudgetMaxModelCalls(), intValue(cfg.get("maxModelCalls")), DEFAULT_MAX_MODEL_CALLS);
        int timeoutSec = firstPositive(
                run.getBudgetTimeoutSec(), intValue(cfg.get("timeoutSec")), DEFAULT_TIMEOUT_SEC);

        BigDecimal maxCost = decimalValue(cfg.get("maxCost"));
        String currency = stringValue(cfg.get("costCurrency"), DEFAULT_CURRENCY);
        // 总调用兜底：未显式配置时按「步数预算 ×5」放大，但不低于硬下限
        int configuredToolCalls = firstPositive(0, intValue(cfg.get("maxToolCalls")), 0);
        int maxToolCalls = configuredToolCalls > 0
                ? configuredToolCalls
                : Math.max(TOOL_CALL_HARD_FLOOR, maxSteps * 5);
        int loopRepeatLimit = firstPositive(
                0, intValue(cfg.get("loopRepeatLimit")), DEFAULT_LOOP_REPEAT_LIMIT);

        BigDecimal pricePrompt = decimalOrZero(cfg.get("pricePer1kPrompt"));
        BigDecimal priceCompletion = decimalOrZero(cfg.get("pricePer1kCompletion"));

        return new AgentBudgetPolicy(maxSteps, maxModelCalls, timeoutSec, maxCost, currency,
                maxToolCalls, loopRepeatLimit, pricePrompt, priceCompletion);
    }

    /** 总工具调用上限（兜底值恒 > 0）。 */
    public int effectiveMaxToolCalls() {
        return maxToolCalls > 0 ? maxToolCalls : TOOL_CALL_HARD_FLOOR;
    }

    /** 剩余可派发步数（可能为负 → 0）。 */
    public int remainingSteps(int usedSteps) {
        return Math.max(0, maxSteps - usedSteps);
    }

    /**
     * 按配置的千 token 单价估算一次模型调用费用；未配置单价时返回 0（Mock 场景下无费用）。
     */
    public BigDecimal estimateCost(Long promptTokens, Long completionTokens) {
        long prompt = promptTokens == null ? 0L : Math.max(0L, promptTokens);
        long completion = completionTokens == null ? 0L : Math.max(0L, completionTokens);
        BigDecimal cost = pricePer1kPrompt
                .multiply(BigDecimal.valueOf(prompt))
                .add(pricePer1kCompletion.multiply(BigDecimal.valueOf(completion)))
                .divide(BigDecimal.valueOf(1000), 8, RoundingMode.HALF_UP);
        return cost.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : cost;
    }

    // ------------------------------------------------------------------
    // 安全的类型转换
    // ------------------------------------------------------------------

    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> typed = new java.util.LinkedHashMap<>();
            raw.forEach((k, v) -> typed.put(String.valueOf(k), v));
            return typed;
        }
        return Map.of();
    }

    private static Integer intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static BigDecimal decimalValue(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.doubleValue());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static BigDecimal decimalOrZero(Object value) {
        BigDecimal decimal = decimalValue(value);
        return decimal == null ? BigDecimal.ZERO : decimal;
    }

    private static String stringValue(Object value, String fallback) {
        if (value instanceof String text && !text.isBlank()) {
            return text.trim().toUpperCase();
        }
        return fallback;
    }

    /**
     * 取第一个 &gt; 0 的候选值；全为空/非正时用默认值。
     */
    private static int firstPositive(Integer primary, Integer secondary, int fallback) {
        if (primary != null && primary > 0) {
            return primary;
        }
        if (secondary != null && secondary > 0) {
            return secondary;
        }
        return fallback;
    }
}
