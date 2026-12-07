package com.xiaozhaios.task.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * POST /api/v1/tasks/runs 请求体（内部扩展：供 Chat Agent 模式创建后台任务）。
 * OpenAPI 只定义了 GET /api/v1/tasks/runs，此处为 additive 扩展，不改变既有契约。
 *
 * <p>AC-AGENT-004 追加的预算参数（均可选，缺省走 schema 默认值 10/20/300）：</p>
 * <ul>
 *   <li>{@code maxSteps} —— 最大执行步数（写入 {@code agent_run.budget_max_steps}）</li>
 *   <li>{@code maxModelCalls} —— 最大模型调用次数（{@code budget_max_model_calls}）</li>
 *   <li>{@code timeoutSec} —— 最大执行时间秒数（{@code budget_timeout_sec}）</li>
 *   <li>{@code maxCost / costCurrency} —— 费用预算（落在 {@code allowed_scope_json.budget}）</li>
 *   <li>{@code maxToolCalls} —— 工具调用总上限兜底（{@code allowed_scope_json.budget}）</li>
 *   <li>{@code loopRepeatLimit} —— 同工具同参数连续重复阈值（{@code allowed_scope_json.budget}）</li>
 * </ul>
 */
public record CreateAgentTaskRequest(
        String goal,
        String sourceType,
        List<String> kbIds,
        List<String> fileIds,
        List<String> grantIds,
        String providerId,
        String model,
        Integer maxSteps,
        Integer maxModelCalls,
        Integer timeoutSec,
        BigDecimal maxCost,
        String costCurrency,
        Integer maxToolCalls,
        Integer loopRepeatLimit,
        /**
         * 可控多步骤规划（仅测试/演示用）：显式指定步骤序列或步数。
         * 传数字 N 表示生成 N 个 kb.search 步骤；传数组则按
         * {@code [{"toolKey":"...","args":{...}}]} 逐个生成。
         * 默认 null = 完全按模型规划，行为不变。
         */
        Object planSteps
) {
}
