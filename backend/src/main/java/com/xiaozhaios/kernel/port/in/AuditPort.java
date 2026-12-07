package com.xiaozhaios.kernel.port.in;

import java.util.Map;

/**
 * Inbound port exposed by `sys` module for append-only sanitized audit logging.
 */
public interface AuditPort {

    void recordEvent(AuditCommand command);

    record AuditCommand(
            String ownerId,
            String actorType,
            String actorId,
            String module,
            String action,
            String targetType,
            String targetId,
            String decision,
            String reasonCode,
            Map<String, Object> sanitizedMeta,
            String taskRunId,
            String stepId
    ) {
    }
}
