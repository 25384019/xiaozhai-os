package com.xiaozhaios.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 工具调用尝试与在途回执（tool_invocation_attempt）。
 *
 * <p>receipt_status 为 NULL 表示「在途」；若进程在写回执前崩溃，
 * 该行会保留在途状态，步骤则进入 PENDING_RECONCILE，等待人工核对，绝不盲目重试。</p>
 */
@Data
@TableName(value = "tool_invocation_attempt", autoResultMap = true)
public class ToolInvocationAttempt {

    @TableId(value = "attempt_id", type = IdType.INPUT)
    private String attemptId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("step_id")
    private String stepId;

    @TableField("attempt_no")
    private Integer attemptNo;

    @TableField("tool_key")
    private String toolKey;

    @TableField("tool_version")
    private String toolVersion;

    @TableField(value = "sanitized_args_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> sanitizedArgs;

    /** NULL（在途）| SUCCEEDED | FAILED | UNKNOWN_EFFECT */
    @TableField("receipt_status")
    private String receiptStatus;

    @TableField(value = "receipt_body_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> receiptBody;

    @TableField("latency_ms")
    private Long latencyMs;

    @TableField("started_at")
    private LocalDateTime startedAt;

    @TableField("finished_at")
    private LocalDateTime finishedAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
