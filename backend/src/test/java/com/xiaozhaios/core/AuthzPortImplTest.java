package com.xiaozhaios.core;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.xiaozhaios.auth.entity.AuthApproval;
import com.xiaozhaios.auth.entity.AuthGrant;
import com.xiaozhaios.auth.mapper.AuthApprovalTicketMapper;
import com.xiaozhaios.auth.mapper.AuthGrantMapper;
import com.xiaozhaios.auth.service.AuthzPortImpl;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AuthzPort 纯逻辑单测（Mockito 模拟 Mapper，不连数据库）：
 * 覆盖授权域/动作/作用域/过期匹配，以及审批单四元组指纹 + 原子消费。
 */
class AuthzPortImplTest {

    private AuthGrantMapper grantMapper;
    private AuthApprovalTicketMapper approvalMapper;
    private AuthzPortImpl authz;

    /** 纯单测没有 MyBatis-Plus 自动装配，这里手动初始化实体表信息，供 LambdaUpdateWrapper 解析列名 */
    @BeforeAll
    static void initMybatisPlusTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "unit-test");
        TableInfoHelper.initTableInfo(assistant, AuthGrant.class);
        TableInfoHelper.initTableInfo(assistant, AuthApproval.class);
    }

    @BeforeEach
    void setUp() {
        grantMapper = mock(AuthGrantMapper.class);
        approvalMapper = mock(AuthApprovalTicketMapper.class);
        authz = new AuthzPortImpl(grantMapper, approvalMapper);
    }

    @Test
    void wildcardActiveGrantAllowsWrite() {
        when(grantMapper.selectBatchIds(List.of("grt_1")))
                .thenReturn(List.of(grant("grt_1", "ACTIVE", "KB", "*", "WRITE", null)));
        assertDoesNotThrow(() -> authz.assertGrantActive(
                "usr_1", List.of("grt_1"), "KB", "kbb_alice_default", "WRITE", null));
    }

    @Test
    void emptyGrantIdsIsRejected() {
        BizException ex = assertThrows(BizException.class, () -> authz.assertGrantActive(
                "usr_1", List.of(), "KB", "kbb_alice_default", "WRITE", null));
        assertEquals(ErrorCode.GRANT_REQUIRED_OR_REVOKED, ex.getErrorCode());
    }

    @Test
    void expiredGrantIsRejected() {
        when(grantMapper.selectBatchIds(List.of("grt_1"))).thenReturn(List.of(
                grant("grt_1", "ACTIVE", "KB", "*", "WRITE", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1))));
        BizException ex = assertThrows(BizException.class, () -> authz.assertGrantActive(
                "usr_1", List.of("grt_1"), "KB", "kbb", "WRITE", null));
        assertEquals(ErrorCode.GRANT_REQUIRED_OR_REVOKED, ex.getErrorCode());
    }

    @Test
    void revokedGrantIsRejected() {
        when(grantMapper.selectBatchIds(List.of("grt_1")))
                .thenReturn(List.of(grant("grt_1", "REVOKED", "KB", "*", "WRITE", null)));
        BizException ex = assertThrows(BizException.class, () -> authz.assertGrantActive(
                "usr_1", List.of("grt_1"), "KB", "kbb", "WRITE", null));
        assertEquals(ErrorCode.GRANT_REQUIRED_OR_REVOKED, ex.getErrorCode());
    }

    @Test
    void readGrantDoesNotCoverWrite() {
        when(grantMapper.selectBatchIds(List.of("grt_read")))
                .thenReturn(List.of(grant("grt_read", "ACTIVE", "KB", "*", "READ", null)));
        assertThrows(BizException.class, () -> authz.assertGrantActive(
                "usr_1", List.of("grt_read"), "KB", "kbb", "WRITE", null));
    }

    @Test
    void nonWildcardScopeMustMatchTarget() {
        when(grantMapper.selectBatchIds(List.of("grt_1")))
                .thenReturn(List.of(grant("grt_1", "ACTIVE", "KB", "kbb_other", "WRITE", null)));
        assertThrows(BizException.class, () -> authz.assertGrantActive(
                "usr_1", List.of("grt_1"), "KB", "kbb_alice_default", "WRITE", null));
    }

    @Test
    void approvalMatchingAllFiveFieldsIsConsumed() {
        when(approvalMapper.selectById("apr_1")).thenReturn(approval("hash-abc", "APPROVED", 5L));
        when(approvalMapper.update(any(), any())).thenReturn(1);
        assertDoesNotThrow(() -> authz.verifyAndConsumeApproval(
                "usr_1", "apr_1", "kb.create_note", "kbb_alice_default", 5L, "hash-abc"));
    }

    @Test
    void tamperedParamsHashIsRejected() {
        when(approvalMapper.selectById("apr_1")).thenReturn(approval("hash-abc", "APPROVED", 5L));
        BizException ex = assertThrows(BizException.class, () -> authz.verifyAndConsumeApproval(
                "usr_1", "apr_1", "kb.create_note", "kbb_alice_default", 5L, "hash-TAMPERED"));
        assertEquals(ErrorCode.APPROVAL_MISMATCH, ex.getErrorCode());
    }

    @Test
    void targetVersionDriftIsRejected() {
        when(approvalMapper.selectById("apr_1")).thenReturn(approval("hash-abc", "APPROVED", 5L));
        BizException ex = assertThrows(BizException.class, () -> authz.verifyAndConsumeApproval(
                "usr_1", "apr_1", "kb.create_note", "kbb_alice_default", 6L, "hash-abc"));
        assertEquals(ErrorCode.APPROVAL_MISMATCH, ex.getErrorCode());
    }

    @Test
    void pendingApprovalCannotBeConsumed() {
        when(approvalMapper.selectById("apr_1")).thenReturn(approval("hash-abc", "PENDING", 5L));
        BizException ex = assertThrows(BizException.class, () -> authz.verifyAndConsumeApproval(
                "usr_1", "apr_1", "kb.create_note", "kbb_alice_default", 5L, "hash-abc"));
        assertEquals(ErrorCode.APPROVAL_MISMATCH, ex.getErrorCode());
    }

    private AuthGrant grant(String id, String status, String domain, String scope,
                            String action, LocalDateTime expiresAt) {
        AuthGrant grant = new AuthGrant();
        grant.setGrantId(id);
        grant.setOwnerId("usr_1");
        grant.setGranteeType("AGENT");
        grant.setStatus(status);
        grant.setResourceDomain(domain);
        grant.setResourceScopeRef(scope);
        grant.setActionScope(action);
        grant.setExpiresAt(expiresAt);
        grant.setGrantVersion(1L);
        return grant;
    }

    private AuthApproval approval(String hash, String status, Long targetVersion) {
        AuthApproval approval = new AuthApproval();
        approval.setApprovalId("apr_1");
        approval.setOwnerId("usr_1");
        approval.setTaskRunId("tsk_1");
        approval.setStepId("stp_1");
        approval.setActionType("kb.create_note");
        approval.setTargetId("kbb_alice_default");
        approval.setTargetVersion(targetVersion);
        approval.setCanonicalParamsHash(hash);
        approval.setImpactSummary("测试审批单");
        approval.setStatus(status);
        approval.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10));
        return approval;
    }
}
