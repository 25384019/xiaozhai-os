package com.xiaozhaios.kernel.port.in;

import java.util.List;

/**
 * Inbound port exposed by `auth` module for real-time Grant & Approval verification
 * before executing Agent steps or external model sends.
 */
public interface AuthzPort {

    /**
     * Verifies at least one ACTIVE, non-expired grant covers the requested resource domain, scope, and action.
     * Throws BizException(GRANT_REQUIRED_OR_REVOKED) if check fails.
     */
    void assertGrantActive(String ownerId, List<String> grantIds, String resourceDomain,
                           String resourceScopeRef, String actionScope, String destination);

    /**
     * Verifies an approval ticket is APPROVED, unexpired, and matches target + canonicalParamsHash,
     * then atomically transitions it to CONSUMED.
     * Throws BizException(APPROVAL_MISMATCH) on mismatch or expiration.
     */
    void verifyAndConsumeApproval(String ownerId, String approvalId, String actionType,
                                  String targetId, Long targetVersion, String canonicalParamsHash);
}
