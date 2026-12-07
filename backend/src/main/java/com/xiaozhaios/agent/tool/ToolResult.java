package com.xiaozhaios.agent.tool;

import java.util.Map;

/**
 * 一次工具执行的结构化结果。
 *
 * @param body      回执正文（写入 tool_invocation_attempt.receipt_body_json）
 * @param artifact  产物引用（写入 agent_step.artifact_ref_json 与 task_run.artifacts_json）
 * @param write     是否写操作（有外部副作用）
 */
public record ToolResult(
        Map<String, Object> body,
        Map<String, Object> artifact,
        boolean write
) {

    public static ToolResult readOnly(Map<String, Object> body) {
        return new ToolResult(body, null, false);
    }

    public static ToolResult written(Map<String, Object> body, Map<String, Object> artifact) {
        return new ToolResult(body, artifact, true);
    }
}
