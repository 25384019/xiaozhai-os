package com.xiaozhaios.agent.dto;

import java.util.Map;

/**
 * 计划中的单个步骤（序列化进 agent_plan.steps_json）。
 */
public record PlanStep(
        int stepNo,
        String toolKey,
        String toolVersion,
        Map<String, Object> args,
        String summary
) {
}
