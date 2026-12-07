package com.xiaozhaios.task.dto;

import java.util.List;

/**
 * POST /api/v1/tasks/runs/{taskRunId}/provider 请求体：{providerId, model, grantIds}。
 * 只在恢复边界切换模型，不重放任何已发生的副作用。
 */
public record SwitchProviderRequest(
        String providerId,
        String model,
        List<String> grantIds
) {
}
