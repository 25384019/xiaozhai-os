package com.xiaozhaios.auth.dto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * auth 模块请求 / 响应体（字段严格对齐 OpenAPI）。
 */
public final class AuthDtos {

    private AuthDtos() {
    }

    /** 注册请求 */
    public record RegisterRequest(String username, String password, String timezone) {
    }

    /** 登录请求 */
    public record LoginRequest(String username, String password, String deviceLabel) {
    }

    /** 登录响应 */
    public record LoginResponse(String accessToken, Instant expiresAt, UserProfileView user) {
    }

    /** 当前身份、时区、配额与已启用应用 */
    public record UserProfileView(
            String userId,
            String username,
            String role,
            String timezone,
            Long quotaBytes,
            List<String> enabledApps
    ) {
    }

    /** 创建授权请求 */
    public record CreateGrantRequest(
            String granteeType,
            String resourceDomain,
            String resourceScopeRef,
            String actionScope,
            String destination,
            OffsetDateTime expiresAt
    ) {
    }

    /** 授权视图 */
    public record GrantView(
            String grantId,
            String resourceDomain,
            String resourceScopeRef,
            String actionScope,
            String destination,
            Long grantVersion,
            String status,
            Instant expiresAt
    ) {
    }

    /** 审批单视图（在 OpenAPI 必需字段基础上补充 taskRunId / stepId / createdAt，供前端审批卡渲染） */
    public record ApprovalView(
            String approvalId,
            String actionType,
            String targetId,
            Long targetVersion,
            String destination,
            String canonicalParamsHash,
            String impactSummary,
            String status,
            Instant expiresAt,
            String taskRunId,
            String stepId,
            Instant createdAt
    ) {
    }

    /** 审批裁决请求 */
    public record DecisionRequest(String decision, String comment) {
    }
}
