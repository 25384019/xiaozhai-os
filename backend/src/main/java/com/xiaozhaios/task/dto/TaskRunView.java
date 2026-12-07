package com.xiaozhaios.task.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 后台任务快照（OpenAPI TaskRunView）。
 * 必填：taskRunId / status / createdAt；含 planVersion / steps / latestSeq / artifacts / errorCode。
 */
public record TaskRunView(
        String taskRunId,
        String status,
        String subStatus,
        List<Map<String, Object>> artifacts,
        OffsetDateTime createdAt,
        Integer planVersion,
        List<TaskStepView> steps,
        Long latestSeq,
        boolean notificationPending,
        String errorCode
) {

    /** 步骤摘要（TaskRunView.steps 项）。 */
    public record TaskStepView(
            String stepId,
            Integer stepNo,
            String status,
            String toolKey,
            String summary
    ) {
    }
}
