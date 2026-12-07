package com.xiaozhaios.task.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 任务与 Agent 执行 SSE 事件日志（task_event_log，只追加）。
 * seq_id 在任务内严格递增，配合 Last-Event-ID 实现断线重放。
 */
@Data
@TableName(value = "task_event_log", autoResultMap = true)
public class TaskEventLog {

    @TableId(value = "event_id", type = IdType.INPUT)
    private String eventId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("task_run_id")
    private String taskRunId;

    @TableField("seq_id")
    private Long seqId;

    @TableField("event_type")
    private String eventType;

    @TableField(value = "payload_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> payload;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
