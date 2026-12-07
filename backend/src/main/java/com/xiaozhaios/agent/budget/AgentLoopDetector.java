package com.xiaozhaios.agent.budget;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.entity.AgentStep;
import com.xiaozhaios.agent.support.ApprovalFingerprint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 重复工具调用检测（AC-AGENT-004 第 6/7 项）。
 *
 * <p>判定口径：把同一 {@code agent_run} 下的步骤按 {@code (plan_version, step_no)} 排序，
 * 对每个步骤计算「toolKey + 规范化参数」指纹（复用审批指纹算法，保证与
 * {@code auth_approval.canonical_params_hash} 同一套 canonical JSON 语义），
 * 统计<b>连续</b>相同指纹的长度。任一连续段长度达到阈值即判定为死循环。</p>
 *
 * <p>SKIPPED / CANCELLED 的步骤不计入连续段（它们没有被真正派发，
 * 例如工具被用户停用而跳过，重复跳过不等于死循环）。</p>
 *
 * <p>本类纯计算，不访问数据库，便于单测覆盖。</p>
 */
public final class AgentLoopDetector {

    private AgentLoopDetector() {
    }

    /** 步骤的「工具 + 参数」指纹。 */
    public static String stepFingerprint(ObjectMapper objectMapper, AgentStep step) {
        Map<String, Object> args = step.getArgs() == null ? Map.of() : step.getArgs();
        return ApprovalFingerprint.compute(objectMapper, step.getToolKey(), null, null, args);
    }

    /** 把一个步骤集合排序为执行顺序：先按计划版本，再按步骤序号。 */
    public static List<AgentStep> ordered(List<AgentStep> steps) {
        List<AgentStep> copy = new ArrayList<>(steps == null ? List.of() : steps);
        copy.sort(Comparator
                .comparing((AgentStep step) -> step.getPlanVersion() == null ? 0 : step.getPlanVersion())
                .thenComparing(step -> step.getStepNo() == null ? 0 : step.getStepNo()));
        return copy;
    }

    /**
     * 计算每个步骤「截至自身为止的连续相同指纹长度」。
     *
     * @return stepId → 连续重复次数（≥1）；被跳过/取消的步骤不在结果中
     */
    public static Map<String, Integer> consecutiveRepeatCounts(ObjectMapper objectMapper,
                                                               List<AgentStep> steps) {
        Map<String, Integer> result = new LinkedHashMap<>();
        String previousFingerprint = null;
        int streak = 0;
        for (AgentStep step : ordered(steps)) {
            if (isNotDispatched(step)) {
                // 跳过/取消不打断也不计入连续段：保持上一段的 fingerprint 状态不变
                continue;
            }
            String fingerprint = stepFingerprint(objectMapper, step);
            if (fingerprint.equals(previousFingerprint)) {
                streak++;
            } else {
                previousFingerprint = fingerprint;
                streak = 1;
            }
            result.put(step.getStepId(), streak);
        }
        return result;
    }

    /**
     * 找出第一个达到循环阈值的步骤（按执行顺序）。
     *
     * @return 命中死循环的步骤；没有则 {@code null}
     */
    public static AgentStep firstLoopingStep(ObjectMapper objectMapper,
                                             List<AgentStep> steps,
                                             int repeatLimit) {
        if (repeatLimit <= 0) {
            return null;
        }
        Map<String, Integer> counts = consecutiveRepeatCounts(objectMapper, steps);
        for (AgentStep step : ordered(steps)) {
            Integer count = counts.get(step.getStepId());
            if (count != null && count >= repeatLimit) {
                return step;
            }
        }
        return null;
    }

    private static boolean isNotDispatched(AgentStep step) {
        String status = step.getStatus();
        return "SKIPPED".equals(status) || "CANCELLED".equals(status);
    }
}
