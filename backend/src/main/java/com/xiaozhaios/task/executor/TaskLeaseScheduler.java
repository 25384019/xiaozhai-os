package com.xiaozhaios.task.executor;

import com.xiaozhaios.agent.service.AgentRuntimeService;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskEventService;
import com.xiaozhaios.task.service.TaskNotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台任务执行器（@Scheduled + DB 租约，零 Quartz）。
 *
 * <p>每一轮：</p>
 * <ol>
 *   <li>扫描 QUEUED / 租约过期的可恢复任务；</li>
 *   <li>用 MyBatis 条件更新抢占租约：
 *       {@code UPDATE ... WHERE task_run_id=? AND lease_version=? AND (...)}，
 *       <b>影响行数 == 1 才算拿到执行权</b>，否则说明被别的节点抢走，立刻放弃；</li>
 *   <li>把任务交给 Agent 状态机执行；</li>
 *   <li>结束后仅当自己仍持有租约时释放（避免误清他人租约）。</li>
 * </ol>
 */
@Component
public class TaskLeaseScheduler {

    private static final Logger log = LoggerFactory.getLogger(TaskLeaseScheduler.class);

    private static final int BATCH_SIZE = 8;

    private final TaskRunMapper taskRunMapper;
    private final AgentRuntimeService agentRuntimeService;
    private final TaskEventService eventService;
    private final TaskNotificationService notificationService;

    public TaskLeaseScheduler(TaskRunMapper taskRunMapper,
                              AgentRuntimeService agentRuntimeService,
                              TaskEventService eventService,
                              TaskNotificationService notificationService) {
        this.taskRunMapper = taskRunMapper;
        this.agentRuntimeService = agentRuntimeService;
        this.eventService = eventService;
        this.notificationService = notificationService;
    }

    @Scheduled(fixedDelayString = "${xiaozhai.task.scan-interval-ms:2000}",
            initialDelayString = "${xiaozhai.task.scan-initial-delay-ms:3000}")
    public void scanAndExecute() {
        LocalDateTime now = utcNow();
        List<TaskRun> candidates;
        try {
            candidates = taskRunMapper.selectRunnable(now, BATCH_SIZE);
        } catch (RuntimeException ex) {
            log.warn("任务扫描失败（数据库不可用？）", ex);
            sweepNotifications();
            return;
        }
        for (TaskRun candidate : candidates) {
            String taskRunId = candidate.getTaskRunId();
            LocalDateTime expiresAt = utcNow().plusSeconds(AgentRuntimeService.LEASE_TTL_SECONDS);
            int acquired;
            try {
                acquired = taskRunMapper.acquireLease(taskRunId, candidate.getLeaseVersion(),
                        AgentRuntimeService.NODE_ID, expiresAt, now);
            } catch (RuntimeException ex) {
                log.warn("租约抢占异常 taskRunId={}", taskRunId, ex);
                continue;
            }
            if (acquired != 1) {
                // 乐观锁失败：被其它节点抢走或状态已变化，绝不重复执行
                log.debug("租约抢占失败，跳过 taskRunId={} leaseVersion={}", taskRunId, candidate.getLeaseVersion());
                continue;
            }
            try {
                agentRuntimeService.execute(taskRunId);
            } catch (RuntimeException ex) {
                log.error("任务执行异常 taskRunId={}", taskRunId, ex);
                markInterrupted(taskRunId, ex);
            } finally {
                taskRunMapper.releaseLeaseIfOwner(taskRunId, AgentRuntimeService.NODE_ID, utcNow());
            }
        }
        sweepNotifications();
    }

    /**
     * 通知补投（AC-TASK-007）：与本轮任务执行解耦，任何失败都不得影响调度。
     *
     * <p>放在执行循环之后调用，本轮刚进入终态的任务当轮就能收到通知；
     * 扫描/投递失败时只记日志，任务侧的 {@code notification_delivered_at} 保持 NULL，
     * 下一轮（或服务重启后）自然补投。</p>
     */
    private void sweepNotifications() {
        try {
            int delivered = notificationService.sweep();
            if (delivered > 0) {
                log.info("通知补投完成，本轮新投递 {} 条", delivered);
            }
        } catch (RuntimeException ex) {
            log.warn("通知补投失败（不影响任务调度，下一轮重试）", ex);
        }
    }

    /**
     * 执行器自身异常兜底：把任务置 FAILED 并发事件，避免任务永久卡在 RUNNING。
     * 注意：业务级失败由 AgentRuntimeService 自己处理，这里仅兜住未预期异常。
     */
    private void markInterrupted(String taskRunId, RuntimeException ex) {
        try {
            TaskRun run = taskRunMapper.selectById(taskRunId);
            if (run == null || "CANCELLED".equals(run.getStatus())) {
                return;
            }
            LocalDateTime now = utcNow();
            run.setStatus("FAILED");
            run.setSubStatus(null);
            run.setErrorCode("INTERNAL_ERROR");
            run.setFinishedAt(now);
            run.setLeaseExpiresAt(null);
            run.setUpdatedAt(now);
            taskRunMapper.updateById(run);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("status", "FAILED");
            payload.put("errorCode", "INTERNAL_ERROR");
            payload.put("message", String.valueOf(ex.getMessage()));
            payload.put("reference", IdGenerator.nextTraceId());
            eventService.append(run.getOwnerId(), taskRunId, "task.completed", payload);
        } catch (RuntimeException nested) {
            log.error("任务异常兜底失败 taskRunId={}", taskRunId, nested);
        }
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
