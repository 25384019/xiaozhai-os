package com.xiaozhaios.sys.dto;

import java.time.Instant;

/**
 * sys 模块响应体。
 */
public final class SysDtos {

    private SysDtos() {
    }

    /** 审计事件脱敏视图 */
    public record AuditEventView(
            String eventId,
            String traceId,
            String taskRunId,
            String stepId,
            String action,
            String decision,
            String reasonCode,
            Instant createdAt
    ) {
    }

    /** 健康检查响应 */
    public record HealthView(String status, java.util.Map<String, Object> components) {
    }
}
