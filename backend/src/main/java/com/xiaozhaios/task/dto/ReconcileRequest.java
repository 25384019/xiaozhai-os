package com.xiaozhaios.task.dto;

/**
 * POST /api/v1/tasks/runs/{taskRunId}/reconcile 请求体：
 * {stepId, outcome: CONFIRMED_APPLIED | CONFIRMED_NOT_APPLIED | ABANDON, evidence}。
 */
public record ReconcileRequest(
        String stepId,
        String outcome,
        String evidence
) {
}
