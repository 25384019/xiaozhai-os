package com.xiaozhaios.auth.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 高风险操作审批单 auth_approval */
@Data
@TableName("auth_approval")
public class AuthApproval {

    @TableId
    private String approvalId;
    private String ownerId;
    private String taskRunId;
    private String stepId;
    private String actionType;
    private String targetId;
    private Long targetVersion;
    private String destination;
    private String canonicalParamsHash;
    private String impactSummary;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime decidedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
