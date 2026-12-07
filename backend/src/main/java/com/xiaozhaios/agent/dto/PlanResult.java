package com.xiaozhaios.agent.dto;

import java.util.List;

/**
 * 规划器输出：模型标识 + 步骤清单 + token 用量 + 调用元信息。
 *
 * <p>{@code estimated / firstTokenLatencyMs / totalLatencyMs / finishReason} 用于
 * AC-AGENT-004 的用量落库（{@code ai_model_usage}），便于事后核对预算消耗。</p>
 */
public record PlanResult(
        String model,
        String rawText,
        List<PlanStep> steps,
        Long promptTokens,
        Long completionTokens,
        boolean estimated,
        long firstTokenLatencyMs,
        long totalLatencyMs,
        String finishReason
) {

    /** 兼容只关心模型/文本/步骤/token 的调用方。 */
    public PlanResult(String model, String rawText, List<PlanStep> steps,
                      Long promptTokens, Long completionTokens) {
        this(model, rawText, steps, promptTokens, completionTokens, false, 0L, 0L, "stop");
    }
}
