package com.xiaozhaios.sys.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.sys.dto.SysDtos;
import com.xiaozhaios.sys.entity.SysAuditEvent;
import com.xiaozhaios.sys.mapper.SysAuditEventMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 系统接口：健康检查（permitAll）与当前用户脱敏审计查询。
 */
@RestController
@RequestMapping("/api/v1/sys")
public class SysController {

    private static final ExecutorService PROBE_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "sys-health-probe");
        thread.setDaemon(true);
        return thread;
    });

    private final DataSource dataSource;
    private final SysAuditEventMapper auditEventMapper;

    public SysController(DataSource dataSource, SysAuditEventMapper auditEventMapper) {
        this.dataSource = dataSource;
        this.auditEventMapper = auditEventMapper;
    }

    @GetMapping("/health")
    public SysDtos.HealthView health() {
        Map<String, Object> components = new LinkedHashMap<>();
        boolean databaseUp = checkDatabase();
        components.put("database", databaseUp ? "UP" : "DOWN");
        components.put("storage", "UP");
        components.put("api", "UP");
        return new SysDtos.HealthView(databaseUp ? "UP" : "DEGRADED", components);
    }

    @GetMapping("/audit-events")
    public PageResponse<SysDtos.AuditEventView> auditEvents(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String taskRunId,
            @RequestParam(required = false) String traceId) {
        String ownerId = CurrentUserContext.requireUserId();
        List<SysAuditEvent> rows = auditEventMapper.selectList(Wrappers.<SysAuditEvent>lambdaQuery()
                .eq(SysAuditEvent::getOwnerId, ownerId)
                .eq(taskRunId != null && !taskRunId.isBlank(), SysAuditEvent::getTaskRunId, taskRunId)
                .eq(traceId != null && !traceId.isBlank(), SysAuditEvent::getTraceId, traceId)
                .orderByDesc(SysAuditEvent::getCreatedAt));
        List<SysDtos.AuditEventView> views = rows.stream().map(row -> new SysDtos.AuditEventView(
                row.getEventId(),
                row.getTraceId(),
                row.getTaskRunId(),
                row.getStepId(),
                row.getAction(),
                row.getDecision(),
                row.getReasonCode(),
                row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant(ZoneOffset.UTC)
        )).toList();
        return Paging.slice(views, cursor, limit);
    }

    private boolean checkDatabase() {
        // 数据库不可达时 getConnection 可能长时间阻塞，这里加 2s 上限，避免健康检查把请求线程挂死
        Future<Boolean> future = PROBE_EXECUTOR.submit(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return connection.isValid(2);
            } catch (Exception ex) {
                return false;
            }
        });
        try {
            return future.get(2, TimeUnit.SECONDS);
        } catch (Exception ex) {
            future.cancel(true);
            return false;
        }
    }
}
