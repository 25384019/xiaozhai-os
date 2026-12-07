package com.xiaozhaios.task.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 持久化后台任务执行表（task_run）。调度采用 DB 租约 + lease_version 乐观锁，零 Quartz。
 */
@Data
@TableName(value = "task_run", autoResultMap = true)
public class TaskRun {

    @TableId(value = "task_run_id", type = IdType.INPUT)
    private String taskRunId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("schedule_id")
    private String scheduleId;

    @TableField("trigger_key")
    private String triggerKey;

    /** CHAT_AGENT | MANUAL | IMPORT */
    @TableField("source_type")
    private String sourceType;

    /** QUEUED | RUNNING | SUCCEEDED | PARTIAL | FAILED | PENDING_RECONCILE | CANCELLED */
    @TableField("status")
    private String status;

    /** WAITING_APPROVAL | WAITING_CLARIFICATION | PAUSED | RECOVERING */
    @TableField(value = "sub_status", updateStrategy = FieldStrategy.ALWAYS)
    private String subStatus;

    @TableField("lease_owner")
    private String leaseOwner;

    @TableField("lease_version")
    private Long leaseVersion;

    @TableField(value = "lease_expires_at", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime leaseExpiresAt;

    @TableField(value = "grant_ids_json", typeHandler = JacksonTypeHandler.class)
    private List<String> grantIds;

    @TableField(value = "artifacts_json", typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> artifacts;

    @TableField(value = "error_code", updateStrategy = FieldStrategy.ALWAYS)
    private String errorCode;

    @TableField("trace_id")
    private String traceId;

    @TableField(value = "finished_at", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime finishedAt;

    /** PAUSE | CANCEL */
    @TableField(value = "interrupt_requested", updateStrategy = FieldStrategy.ALWAYS)
    private String interruptRequested;

    @TableField("notification_delivered_at")
    private LocalDateTime notificationDeliveredAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
