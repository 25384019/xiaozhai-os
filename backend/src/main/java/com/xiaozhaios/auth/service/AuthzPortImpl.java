package com.xiaozhaios.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.auth.entity.AuthApproval;
import com.xiaozhaios.auth.entity.AuthGrant;
import com.xiaozhaios.auth.mapper.AuthApprovalTicketMapper;
import com.xiaozhaios.auth.mapper.AuthGrantMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuthzPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * 授权与高风险审批核验：Agent 执行写操作前必须通过本 Port。
 * - assertGrantActive：授权范围必须 ACTIVE 且未过期、域/动作/作用域匹配；
 * - verifyAndConsumeApproval：审批单必须 APPROVED 且四元组指纹完全匹配后原子置 CONSUMED。
 */
@Service
public class AuthzPortImpl implements AuthzPort {

    private static final Logger log = LoggerFactory.getLogger(AuthzPortImpl.class);

    private final AuthGrantMapper grantMapper;
    private final AuthApprovalTicketMapper approvalMapper;

    public AuthzPortImpl(AuthGrantMapper grantMapper, AuthApprovalTicketMapper approvalMapper) {
        this.grantMapper = grantMapper;
        this.approvalMapper = approvalMapper;
    }

    @Override
    public void assertGrantActive(String ownerId, List<String> grantIds, String resourceDomain,
                                  String resourceScopeRef, String actionScope, String destination) {
        if (grantIds == null || grantIds.isEmpty()) {
            throw new BizException(ErrorCode.GRANT_REQUIRED_OR_REVOKED, "缺少授权范围（grantIds 为空）");
        }
        List<AuthGrant> grants = grantMapper.selectBatchIds(grantIds);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (AuthGrant grant : grants) {
            if (!Objects.equals(ownerId, grant.getOwnerId())) {
                continue;
            }
            if (!"ACTIVE".equals(grant.getStatus())) {
                continue;
            }
            if (grant.getExpiresAt() != null && !grant.getExpiresAt().isAfter(now)) {
                continue;
            }
            if (!matchesDomain(grant.getResourceDomain(), resourceDomain)) {
                continue;
            }
            if (!matchesAction(grant.getActionScope(), actionScope)) {
                continue;
            }
            String scope = grant.getResourceScopeRef();
            // 授权范围必须是 * 或与调用的目标引用完全一致（resourceScopeRef 为空视为不匹配具体范围）
            if (scope != null && !"*".equals(scope) && !scope.equals(resourceScopeRef)) {
                continue;
            }
            if ("EXTERNAL_SEND".equalsIgnoreCase(actionScope)) {
                if (destination == null || grant.getDestination() == null
                        || !destination.equalsIgnoreCase(grant.getDestination())) {
                    continue;
                }
            }
            return;
        }
        log.info("grant check denied owner={} domain={} action={} scope={}",
                ownerId, resourceDomain, actionScope, resourceScopeRef);
        throw new BizException(ErrorCode.GRANT_REQUIRED_OR_REVOKED);
    }

    @Override
    public void verifyAndConsumeApproval(String ownerId, String approvalId, String actionType,
                                         String targetId, Long targetVersion, String canonicalParamsHash) {
        if (approvalId == null || approvalId.isBlank()) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "缺少审批单 ID");
        }
        AuthApproval approval = approvalMapper.selectById(approvalId);
        if (approval == null || !Objects.equals(ownerId, approval.getOwnerId())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH);
        }
        if (!"APPROVED".equals(approval.getStatus())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批单尚未通过或已被消费");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (approval.getExpiresAt() == null || !approval.getExpiresAt().isAfter(now)) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批单已过期");
        }
        if (!equalsIgnoreCase(actionType, approval.getActionType())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批动作类型不匹配");
        }
        if (!Objects.equals(targetId, approval.getTargetId())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批目标对象不匹配");
        }
        if (!Objects.equals(targetVersion, approval.getTargetVersion())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批目标版本不匹配（可能已漂移）");
        }
        if (canonicalParamsHash == null
                || !canonicalParamsHash.equalsIgnoreCase(approval.getCanonicalParamsHash())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批参数指纹不匹配");
        }

        int updated = approvalMapper.update(null, Wrappers.<AuthApproval>lambdaUpdate()
                .eq(AuthApproval::getApprovalId, approvalId)
                .eq(AuthApproval::getStatus, "APPROVED")
                .set(AuthApproval::getStatus, "CONSUMED")
                .set(AuthApproval::getUpdatedAt, now));
        if (updated != 1) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批单并发消费冲突");
        }
    }

    private boolean matchesDomain(String granted, String requested) {
        if (granted == null || requested == null) {
            return false;
        }
        return "*".equals(granted) || granted.equalsIgnoreCase(requested);
    }

    private boolean matchesAction(String granted, String requested) {
        if (granted == null || requested == null) {
            return false;
        }
        // READ 授权可视作涵盖查询；其余必须精确匹配
        return granted.equalsIgnoreCase(requested);
    }

    private boolean equalsIgnoreCase(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }
}
