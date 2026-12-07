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
 * Agent 步骤执行表（agent_step）。
 *
 * <p>注意：`idempotency_key` 在这里复用为「步骤参数规范指纹」，
 * 与 auth_approval.canonical_params_hash 完全同源，便于审批挂起后重新计算并比对是否被篡改。</p>
 */
@Data
@TableName(value = "agent_step", autoResultMap = true)
public class AgentStep {

    @TableId(value = "step_id", type = IdType.INPUT)
    private String stepId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("agent_run_id")
    private String agentRunId;

    @TableField("plan_version")
    private Integer planVersion;

    @TableField("step_no")
    private Integer stepNo;

    /** PENDING | WAITING_APPROVAL | DISPATCHED | SUCCEEDED | FAILED | PENDING_RECONCILE | SKIPPED | CANCELLED */
    @TableField("status")
    private String status;

    @TableField("tool_key")
    private String toolKey;

    @TableField("tool_version")
    private String toolVersion;

    @TableField(value = "args_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> args;

    @TableField("idempotency_key")
    private String idempotencyKey;

    @TableField("approval_id")
    private String approvalId;

    @TableField(value = "artifact_ref_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> artifactRef;

    @TableField("dispatched_at")
    private LocalDateTime dispatchedAt;

    @TableField("finished_at")
    private LocalDateTime finishedAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
