package com.xiaozhaios.sys.service;

import com.xiaozhaios.kernel.audit.AuditSanitizer;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.kernel.web.TraceIdFilter;
import com.xiaozhaios.sys.entity.SysAuditEvent;
import com.xiaozhaios.sys.mapper.SysAuditEventMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

/**
 * AuditPort 实现：向 sys_audit_event 追加脱敏审计事件。
 * decision 只允许 ALLOW | DENY | ERROR；trace_id 取当前请求链路 ID。
 */
@Service
public class AuditService implements AuditPort {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final Set<String> ALLOWED_DECISIONS = Set.of("ALLOW", "DENY", "ERROR");

    private final SysAuditEventMapper auditEventMapper;

    public AuditService(SysAuditEventMapper auditEventMapper) {
        this.auditEventMapper = auditEventMapper;
    }

    @Override
    public void recordEvent(AuditCommand command) {
        if (command == null) {
            return;
        }
        try {
            SysAuditEvent event = new SysAuditEvent();
            event.setEventId(IdGenerator.nextId("aud_"));
            event.setOwnerId(command.ownerId());
            String traceId = TraceIdFilter.currentTraceId();
            event.setTraceId(traceId == null || traceId.isBlank() ? IdGenerator.nextTraceId() : traceId);
            event.setActorType(normalizeActorType(command.actorType()));
            event.setActorId(command.actorId());
            event.setModule(requireOrDefault(command.module(), "system"));
            event.setAction(requireOrDefault(command.action(), "unknown"));
            event.setTargetType(requireOrDefault(command.targetType(), "UNKNOWN"));
            event.setTargetId(command.targetId());
            event.setDecision(normalizeDecision(command.decision()));
            event.setReasonCode(command.reasonCode());
            event.setSanitizedMetaJson(sanitize(command.sanitizedMeta()));
            event.setTaskRunId(command.taskRunId());
            event.setStepId(command.stepId());
            event.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            auditEventMapper.insert(event);
        } catch (RuntimeException ex) {
            // 审计写失败不能拖垮业务主链路
            log.warn("audit event write failed: {}", ex.getMessage());
        }
    }

    private String normalizeActorType(String actorType) {
        if (actorType == null) {
            return "SYSTEM";
        }
        String upper = actorType.toUpperCase();
        return switch (upper) {
            case "USER", "AGENT", "SYSTEM" -> upper;
            default -> "SYSTEM";
        };
    }

    private String normalizeDecision(String decision) {
        if (decision == null) {
            return "ERROR";
        }
        String upper = decision.toUpperCase();
        return ALLOWED_DECISIONS.contains(upper) ? upper : "ERROR";
    }

    private String requireOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * 脱敏：先按敏感键名黑名单整体掩码，再做类型归一与长度截断（M-8）。
     *
     * <p>具体规则与覆盖范围见 {@link AuditSanitizer}：键名大小写/下划线/驼峰都归一化比较，
     * 嵌套 Map/List/数组逐层处理，命中即整体替换为 {@code ***REDACTED***}；非敏感字符串
     * 仍截断到 200 字符（保持原有行为，防止整篇正文进审计表）。</p>
     */
    private Map<String, Object> sanitize(Map<String, Object> meta) {
        return AuditSanitizer.sanitize(meta);
    }
}
