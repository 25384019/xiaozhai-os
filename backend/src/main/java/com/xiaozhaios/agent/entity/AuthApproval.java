package com.xiaozhaios.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 高风险审批单（auth_approval）。
 *
 * <p>跨表分工：本类与 Mapper 属于 Worker-Agent，仅用于**创建 PENDING 审批单**；
 * 审批裁决由 Worker-Core 的 `/api/v1/auth/approvals/{id}/decision` 完成，
 * 消费（APPROVED → CONSUMED）只经 `AuthzPort.verifyAndConsumeApproval`，绝不直接改状态。</p>
 */
@Data
@TableName(value = "auth_approval", autoResultMap = true)
public class AuthApproval {

    @TableId(value = "approval_id", type = IdType.INPUT)
    private String approvalId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("task_run_id")
    private String taskRunId;

    @TableField("step_id")
    private String stepId;

    @TableField("action_type")
    private String actionType;

    @TableField("target_id")
    private String targetId;

    @TableField("target_version")
    private Long targetVersion;

    @TableField("destination")
    private String destination;

    @TableField("canonical_params_hash")
    private String canonicalParamsHash;

    @TableField("impact_summary")
    private String impactSummary;

    /** PENDING | APPROVED | REJECTED | EXPIRED | CONSUMED | INVALIDATED */
    @TableField("status")
    private String status;

    @TableField("expires_at")
    private LocalDateTime expiresAt;

    @TableField("decided_at")
    private LocalDateTime decidedAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
