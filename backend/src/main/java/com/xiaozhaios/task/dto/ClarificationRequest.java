package com.xiaozhaios.task.dto;

import java.util.List;

/**
 * POST /api/v1/tasks/runs/{taskRunId}/clarification 请求体：{goal, fileIds, kbIds, grantIds}。
 * 新增授权必须在本次澄清中重新确认。
 */
public record ClarificationRequest(
        String goal,
        List<String> fileIds,
        List<String> kbIds,
        List<String> grantIds
) {
}
