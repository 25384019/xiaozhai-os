package com.xiaozhaios.task.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.mapper.AgentRunMapper;
import com.xiaozhaios.core.entity.WsNotification;
import com.xiaozhaios.core.mapper.WsNotificationMapper;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.dto.TaskNotificationView;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 任务通知中心服务（AC-TASK-007）。
 *
 * <p>设计要点：</p>
 * <ol>
 *   <li><b>投递什么</b>：任务终态 {@code SUCCEEDED / PARTIAL / FAILED / CANCELLED}
 *       与「等用户处理」的挂起态 {@code WAITING_APPROVAL / WAITING_CLARIFICATION}
 *       （另外覆盖 {@code PENDING_RECONCILE} 待人工核对，避免未知写入无人知晓）。</li>
 *   <li><b>去重</b>：{@code dedupe_key = task:{taskRunId}:{eventKey}}，
 *       依赖 {@code ws_notification} 的 {@code uk(owner_id, dedupe_key)} 唯一键；
 *       并发下重复插入抛 {@link DuplicateKeyException} 时优雅忽略。事件类型不同
 *       （例如先 WAITING_APPROVAL、后 SUCCEEDED）会得到不同 dedupe_key，各发一条。</li>
 *   <li><b>补投</b>：调度器每轮扫描 DB —— 终态且 {@code notification_delivered_at IS NULL}
 *       的任务重新投递；投递异常不标记，下一轮自然重试。因为判据完全来自数据库，
 *       服务重启后补投会自然续上。</li>
 *   <li><b>终态标记</b>：只有终态通知送达后才推进 {@code task_run.notification_delivered_at}；
 *       挂起态通知不推进，保证任务之后走到终态时还能再发一条。</li>
 * </ol>
 */
@Service
public class TaskNotificationService {

    private static final Logger log = LoggerFactory.getLogger(TaskNotificationService.class);

    /** 终态集合：终态通知送达后推进 notification_delivered_at。 */
    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");

    /** 通知来源类型（ws_notification.source_type 枚举）。 */
    public static final String SOURCE_TYPE_TASK = "TASK";
    /** 审批来源（预留，本类不写，供其他模块复用同一去重写入通道）。 */
    public static final String SOURCE_TYPE_APPROVAL = "APPROVAL";
    /** 计时器来源（AC-TOOL-002，由 {@code TimerNotificationAdapter} 使用）。 */
    public static final String SOURCE_TYPE_TIMER = "TIMER";

    /** 单条通知摘要里的目标文本上限，避免把长目标整段塞进通知列表。 */
    private static final int GOAL_DISPLAY_LIMIT = 120;

    /** 每轮每类（终态 / 挂起）最多补投多少条，避免一轮扫太久。 */
    public static final int SWEEP_BATCH_SIZE = 20;

    private final TaskRunMapper taskRunMapper;
    private final WsNotificationMapper notificationMapper;
    private final AgentRunMapper agentRunMapper;

    public TaskNotificationService(TaskRunMapper taskRunMapper,
                                   WsNotificationMapper notificationMapper,
                                   AgentRunMapper agentRunMapper) {
        this.taskRunMapper = taskRunMapper;
        this.notificationMapper = notificationMapper;
        this.agentRunMapper = agentRunMapper;
    }

    // ==================================================================
    // 补投（调度器每轮调用）
    // ==================================================================

    /**
     * 扫描并补投通知。返回本轮真正新写入的通知条数。
     *
     * <p>本方法**不吞异常到丢失状态**：单条失败只记日志、不推进
     * {@code notification_delivered_at}，下一轮仍会被扫到并重试。</p>
     */
    public int sweep() {
        return sweep(SWEEP_BATCH_SIZE);
    }

    public int sweep(int batchSize) {
        int delivered = 0;
        delivered += sweepClass("terminal", safeSelect(taskRunMapper::selectTerminalUndelivered, batchSize));
        delivered += sweepClass("waiting", safeSelect(taskRunMapper::selectWaitingAttention, batchSize));
        return delivered;
    }

    private int sweepClass(String kind, List<TaskRun> candidates) {
        int delivered = 0;
        for (TaskRun run : candidates) {
            try {
                if (deliver(run)) {
                    delivered++;
                }
            } catch (RuntimeException ex) {
                // 关键：不推进 notification_delivered_at，下一轮补投
                log.warn("{} 通知投递失败，将在下一轮补投 taskRunId={}", kind, run.getTaskRunId(), ex);
            }
        }
        return delivered;
    }

    private List<TaskRun> safeSelect(java.util.function.IntFunction<List<TaskRun>> selector, int batchSize) {
        try {
            return selector.apply(batchSize);
        } catch (RuntimeException ex) {
            log.warn("通知候选扫描失败（数据库不可用？）", ex);
            return List.of();
        }
    }

    /**
     * 为单个任务投递它当前应得的通知（幂等）。
     *
     * @return true 表示本次真正插入了一条新通知
     */
    public boolean deliver(TaskRun run) {
        if (run == null || run.getTaskRunId() == null || run.getOwnerId() == null) {
            return false;
        }
        String eventKey = eventKeyOf(run);
        if (eventKey == null) {
            return false;
        }
        boolean terminal = TERMINAL.contains(run.getStatus());
        String dedupeKey = dedupeKeyOf(run.getTaskRunId(), eventKey);

        boolean inserted = publishDeduped(run.getOwnerId(), dedupeKey, SOURCE_TYPE_TASK,
                run.getTaskRunId(), titleOf(eventKey), summaryOf(run, eventKey));
        if (terminal) {
            taskRunMapper.markNotificationDelivered(run.getTaskRunId(), utcNow());
        }
        return inserted;
    }

    /**
     * 通用幂等通知写入：供其他模块（如计时器到期、审批提醒）复用本类的去重通道。
     *
     * <p>幂等性完全依赖 {@code ws_notification} 的
     * {@code uk(owner_id, dedupe_key)} 唯一键：先查再插只是减少无谓插入，
     * 并发下另一个节点插入成功时本方法捕获 {@link DuplicateKeyException}
     * 并返回 {@code false}，绝不产生第二条。</p>
     *
     * @return true 表示本次真正新建了一条通知；false 表示此前已存在
     */
    public boolean publishDeduped(String ownerId, String dedupeKey, String sourceType,
                                  String sourceId, String title, String summary) {
        if (ownerId == null || ownerId.isBlank() || dedupeKey == null || dedupeKey.isBlank()) {
            return false;
        }
        if (notificationExists(ownerId, dedupeKey)) {
            return false;
        }
        WsNotification row = buildRow(ownerId, dedupeKey, sourceType, sourceId, title, summary);
        try {
            notificationMapper.insert(row);
            return true;
        } catch (DuplicateKeyException duplicate) {
            // 唯一键 (owner_id, dedupe_key) 兜住并发/重试：同一事件只允许一条
            log.debug("通知已存在，跳过重复写入 dedupeKey={}", dedupeKey);
            return false;
        }
    }

    /**
     * 判定任务当前应投递的事件键；不需要通知时返回 {@code null}。
     *
     * <p>{@code PAUSED} 是用户自己按的暂停，不打扰；{@code QUEUED/RUNNING} 正常执行中也不打扰。</p>
     */
    public static String eventKeyOf(TaskRun run) {
        String status = run.getStatus();
        if (status == null) {
            return null;
        }
        if (TERMINAL.contains(status)) {
            return status;
        }
        if ("PENDING_RECONCILE".equals(status)) {
            return "PENDING_RECONCILE";
        }
        if ("RUNNING".equals(status)) {
            String sub = run.getSubStatus();
            if ("WAITING_APPROVAL".equals(sub)) {
                return "WAITING_APPROVAL";
            }
            if ("WAITING_CLARIFICATION".equals(sub)) {
                return "WAITING_CLARIFICATION";
            }
        }
        return null;
    }

    /** 去重键：{@code task:{taskRunId}:{eventKey}}（同一任务同一事件只一条）。 */
    public static String dedupeKeyOf(String taskRunId, String eventKey) {
        return "task:" + taskRunId + ":" + eventKey;
    }

    // ==================================================================
    // 通知中心查询 / 已读
    // ==================================================================

    /**
     * 通知列表（带 sourceType/sourceId/eventKey，供前端显示类型图标与跳转）。
     * 返回体保持项目约定的 {@code items/nextCursor/hasMore/total}，额外带 {@code unreadCount}。
     */
    public Map<String, Object> listNotifications(String ownerId, String cursor, Integer limit) {
        List<WsNotification> rows = notificationMapper.selectList(Wrappers.<WsNotification>lambdaQuery()
                .eq(WsNotification::getOwnerId, ownerId)
                .orderByDesc(WsNotification::getCreatedAt)
                .orderByDesc(WsNotification::getNotificationId));
        long unread = rows.stream().filter(row -> !Boolean.TRUE.equals(row.getIsRead())).count();

        List<TaskNotificationView> views = new ArrayList<>(rows.size());
        for (WsNotification row : rows) {
            views.add(new TaskNotificationView(
                    row.getNotificationId(),
                    row.getSourceType(),
                    row.getSourceId(),
                    eventKeyFromDedupe(row.getDedupeKey()),
                    row.getTitle(),
                    row.getSummary(),
                    Boolean.TRUE.equals(row.getIsRead()),
                    row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant(ZoneOffset.UTC)));
        }

        PageResponse<TaskNotificationView> page = Paging.slice(views, cursor, limit);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", page.items());
        body.put("nextCursor", page.nextCursor());
        body.put("hasMore", page.hasMore());
        body.put("total", page.total());
        body.put("unreadCount", unread);
        return body;
    }

    public long unreadCount(String ownerId) {
        return notificationMapper.selectCount(Wrappers.<WsNotification>lambdaQuery()
                .eq(WsNotification::getOwnerId, ownerId)
                .eq(WsNotification::getIsRead, false));
    }

    /** 全部标记已读，返回本次实际更新的条数。 */
    public int markAllRead(String ownerId) {
        return notificationMapper.update(null, Wrappers.<WsNotification>lambdaUpdate()
                .eq(WsNotification::getOwnerId, ownerId)
                .eq(WsNotification::getIsRead, false)
                .set(WsNotification::getIsRead, true)
                .set(WsNotification::getUpdatedAt, utcNow()));
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private boolean notificationExists(String ownerId, String dedupeKey) {
        Long count = notificationMapper.selectCount(Wrappers.<WsNotification>lambdaQuery()
                .eq(WsNotification::getOwnerId, ownerId)
                .eq(WsNotification::getDedupeKey, dedupeKey));
        return count != null && count > 0;
    }

    /** 从 dedupe_key 还原事件键（`task:{id}:{eventKey}`）。 */
    public static String eventKeyFromDedupe(String dedupeKey) {
        if (dedupeKey == null) {
            return null;
        }
        int idx = dedupeKey.lastIndexOf(':');
        return idx < 0 ? null : dedupeKey.substring(idx + 1);
    }

    /**
     * 构造一条通知行（task / timer / 其他来源共用）。
     *
     * <p>{@code sourceType} 由调用方给出并落入 {@code ws_notification.source_type}，
     * 便于通知中心按来源显示图标与跳转。</p>
     */
    private WsNotification buildRow(String ownerId, String dedupeKey, String sourceType,
                                    String sourceId, String title, String summary) {
        LocalDateTime now = utcNow();
        WsNotification row = new WsNotification();
        row.setNotificationId(IdGenerator.nextId("ntf_"));
        row.setOwnerId(ownerId);
        row.setDedupeKey(dedupeKey);
        row.setSourceType(sourceType == null || sourceType.isBlank() ? SOURCE_TYPE_TASK : sourceType);
        row.setSourceId(sourceId);
        row.setTitle(title == null || title.isBlank() ? "通知" : title);
        row.setSummary(summary == null ? "" : summary);
        row.setIsRead(false);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    private static String titleOf(String eventKey) {
        return switch (eventKey) {
            case "SUCCEEDED" -> "任务执行成功";
            case "PARTIAL" -> "任务部分成功";
            case "FAILED" -> "任务执行失败";
            case "CANCELLED" -> "任务已取消";
            case "WAITING_APPROVAL" -> "任务待审批";
            case "WAITING_CLARIFICATION" -> "任务等待补充授权或目标";
            case "PENDING_RECONCILE" -> "任务待人工核对";
            default -> "任务通知";
        };
    }

    private String summaryOf(TaskRun run, String eventKey) {
        String goal = displayGoal(run);
        String taskRef = "任务号 " + run.getTaskRunId();
        String errorCode = run.getErrorCode();
        return switch (eventKey) {
            case "SUCCEEDED" -> "「" + goal + "」已完成，产物 "
                    + (run.getArtifacts() == null ? 0 : run.getArtifacts().size()) + " 项。" + taskRef;
            case "PARTIAL" -> "「" + goal + "」部分完成，存在失败步骤"
                    + (errorCode == null ? "" : "（" + errorCode + "）") + "。" + taskRef;
            case "FAILED" -> "「" + goal + "」执行失败"
                    + (errorCode == null ? "" : "，错误码 " + errorCode) + "。" + taskRef;
            case "CANCELLED" -> "「" + goal + "」已被取消。" + taskRef;
            case "WAITING_APPROVAL" -> "「" + goal + "」有高风险操作等待你确认，"
                    + "请到「授权与审批」页裁决。" + taskRef;
            case "WAITING_CLARIFICATION" -> "「" + goal + "」缺少 ACTIVE 授权或目标不完整，"
                    + "请补充后继续（系统不会静默放行）。" + taskRef;
            case "PENDING_RECONCILE" -> "「" + goal + "」的写入结果无法确认，"
                    + "请提交人工核对结论，系统不会自动重试未知写入。" + taskRef;
            default -> "「" + goal + "」状态更新。" + taskRef;
        };
    }

    /** 目标文本：取 agent_run.goal_text，缺失时降级为占位文案。 */
    private String displayGoal(TaskRun run) {
        try {
            AgentRun agentRun = agentRunMapper.selectOne(Wrappers.<AgentRun>lambdaQuery()
                    .eq(AgentRun::getTaskRunId, run.getTaskRunId())
                    .last("LIMIT 1"));
            String goal = agentRun == null ? null : agentRun.getGoalText();
            if (goal == null || goal.isBlank()) {
                return "未记录目标";
            }
            String trimmed = goal.trim().replaceAll("\\s+", " ");
            return trimmed.length() <= GOAL_DISPLAY_LIMIT
                    ? trimmed : trimmed.substring(0, GOAL_DISPLAY_LIMIT) + "…";
        } catch (RuntimeException ex) {
            log.debug("读取任务目标失败，降级为占位文案 taskRunId={}", run.getTaskRunId());
            return "未记录目标";
        }
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}
