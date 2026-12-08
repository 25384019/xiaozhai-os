package com.xiaozhaios.auth;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.xiaozhaios.auth.entity.AuthGrant;
import com.xiaozhaios.auth.mapper.AuthApprovalTicketMapper;
import com.xiaozhaios.auth.mapper.AuthGrantMapper;
import com.xiaozhaios.auth.mapper.AuthSessionMapper;
import com.xiaozhaios.auth.mapper.SysUserMapper;
import com.xiaozhaios.auth.service.AuthService;
import com.xiaozhaios.auth.service.LoginRateLimiter;
import com.xiaozhaios.core.mapper.WsAppRegistryMapper;
import com.xiaozhaios.file.mapper.FileWorkspaceMapper;
import com.xiaozhaios.kb.mapper.KbBaseMapper;
import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.port.in.AuditPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.junit.jupiter.api.BeforeAll;

import java.time.Clock;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 默认授权播种回归测试（SECURITY-REVIEW H-3）。
 *
 * <p>缺陷：{@code ensureDefaultGrants} 只统计 ACTIVE 授权，用户把授权全部撤销后再次登录，
 * 会被自动重新播种，撤销形同虚设。修复后只要该用户历史上存在过<b>任何状态</b>的授权记录
 * （含 REVOKED），登录/注册都不得再补发。</p>
 */
@ExtendWith(MockitoExtension.class)
class DefaultGrantSeedingTest {

    @Mock
    private SysUserMapper userMapper;
    @Mock
    private AuthSessionMapper sessionMapper;
    @Mock
    private AuthGrantMapper grantMapper;
    @Mock
    private AuthApprovalTicketMapper approvalMapper;
    @Mock
    private FileWorkspaceMapper workspaceMapper;
    @Mock
    private KbBaseMapper kbBaseMapper;
    @Mock
    private WsAppRegistryMapper appRegistryMapper;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AuditPort auditPort;

    private AuthService authService;

    /** 纯单测没有 Mapper 扫描过程，Lambda 条件构造器需要先注册实体元数据。 */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), AuthGrant.class);
    }

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userMapper, sessionMapper, grantMapper, approvalMapper,
                workspaceMapper, kbBaseMapper, appRegistryMapper,
                passwordEncoder, new XiaoZhaiProperties(), auditPort,
                new LoginRateLimiter(10, 900, Clock.systemUTC()));
    }

    @Test
    void revokedHistoryBlocksReseedingOnLogin() {
        // 用户曾撤销全部授权：历史行仍在，selectCount 命中 6 条（状态 REVOKED）
        when(grantMapper.selectCount(any())).thenReturn(6L);

        authService.ensureDefaultGrants("usr_revoked");

        verify(grantMapper, never()).insert(any(AuthGrant.class));
    }

    @Test
    void seedingQueryIgnoresGrantStatus() {
        when(grantMapper.selectCount(any())).thenReturn(0L);

        authService.ensureDefaultGrants("usr_new");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<AuthGrant>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(grantMapper).selectCount(captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase(Locale.ROOT);
        // 关键断言：查询条件里不能出现 status，否则撤销后的 REVOKED 行会被忽略并重新播种
        assertFalse(sql.contains("status"),
                "默认授权播种必须统计任何状态的历史记录，不得按 status 过滤；实际 SQL 片段=" + sql);
        assertTrue(sql.contains("owner_id"), "查询必须按 owner 维度");
    }

    @Test
    void seedsOnlyWhenUserHasNoGrantHistory() {
        when(grantMapper.selectCount(any())).thenReturn(0L);

        authService.ensureDefaultGrants("usr_first_login");

        verify(grantMapper, times(6)).insert(any(AuthGrant.class));
    }

    @Test
    void loginAfterRevokingAllGrantsKeepsZeroActiveGrants() {
        // 用户把 6 条默认授权全部撤销：库里仍有 6 条 REVOKED 行
        com.xiaozhaios.auth.entity.SysUser user = new com.xiaozhaios.auth.entity.SysUser();
        user.setUserId("usr_alice");
        user.setUsername("demo_alice");
        user.setPasswordHash("$2a$irrelevant");
        user.setRole("USER");
        user.setStatus("ACTIVE");
        user.setTimezone("Asia/Shanghai");
        user.setQuotaBytes(1024L);
        when(userMapper.selectOne(any())).thenReturn(user);
        when(passwordEncoder.matches("Password123!", user.getPasswordHash())).thenReturn(true);
        when(grantMapper.selectCount(any())).thenReturn(6L);

        authService.login(new com.xiaozhaios.auth.dto.AuthDtos.LoginRequest(
                "demo_alice", "Password123!", "test"), "127.0.0.1");

        // 登录成功，但不得重新播种任何授权（撤销必须保持生效）
        verify(grantMapper, never()).insert(any(AuthGrant.class));
        verify(sessionMapper, times(1)).insert(any(com.xiaozhaios.auth.entity.AuthSession.class));
    }
}
