package com.xiaozhaios.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.auth.dto.AuthDtos;
import com.xiaozhaios.auth.entity.AuthApproval;
import com.xiaozhaios.auth.entity.AuthGrant;
import com.xiaozhaios.auth.entity.AuthSession;
import com.xiaozhaios.auth.entity.SysUser;
import com.xiaozhaios.auth.mapper.AuthApprovalTicketMapper;
import com.xiaozhaios.auth.mapper.AuthGrantMapper;
import com.xiaozhaios.auth.mapper.AuthSessionMapper;
import com.xiaozhaios.auth.mapper.SysUserMapper;
import com.xiaozhaios.core.entity.WsAppRegistry;
import com.xiaozhaios.core.mapper.WsAppRegistryMapper;
import com.xiaozhaios.core.service.WorkspaceCatalog;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.file.entity.FileWorkspace;
import com.xiaozhaios.file.mapper.FileWorkspaceMapper;
import com.xiaozhaios.kb.entity.KbBase;
import com.xiaozhaios.kb.mapper.KbBaseMapper;
import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 认证与授权核心服务：注册 / 登录 / 登出 / 当前身份 / 授权签发与撤销 / 审批单查询与裁决。
 */
@Service
public class AuthService {

    /** 默认存储配额 1GB，与 sys_user.quota_bytes 默认值一致 */
    private static final long DEFAULT_QUOTA_BYTES = 1073741824L;

    private final SysUserMapper userMapper;
    private final AuthSessionMapper sessionMapper;
    private final AuthGrantMapper grantMapper;
    private final AuthApprovalTicketMapper approvalMapper;
    private final FileWorkspaceMapper workspaceMapper;
    private final KbBaseMapper kbBaseMapper;
    private final WsAppRegistryMapper appRegistryMapper;
    private final PasswordEncoder passwordEncoder;
    private final XiaoZhaiProperties properties;
    private final AuditPort auditPort;
    private final LoginRateLimiter loginRateLimiter;

    public AuthService(SysUserMapper userMapper,
                       AuthSessionMapper sessionMapper,
                       AuthGrantMapper grantMapper,
                       AuthApprovalTicketMapper approvalMapper,
                       FileWorkspaceMapper workspaceMapper,
                       KbBaseMapper kbBaseMapper,
                       WsAppRegistryMapper appRegistryMapper,
                       PasswordEncoder passwordEncoder,
                       XiaoZhaiProperties properties,
                       AuditPort auditPort,
                       LoginRateLimiter loginRateLimiter) {
        this.userMapper = userMapper;
        this.sessionMapper = sessionMapper;
        this.grantMapper = grantMapper;
        this.approvalMapper = approvalMapper;
        this.workspaceMapper = workspaceMapper;
        this.kbBaseMapper = kbBaseMapper;
        this.appRegistryMapper = appRegistryMapper;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.auditPort = auditPort;
        this.loginRateLimiter = loginRateLimiter;
    }

    public static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- 注册

    @Transactional
    public AuthDtos.UserProfileView register(AuthDtos.RegisterRequest request) {
        String username = trim(request == null ? null : request.username());
        String password = request == null ? null : request.password();
        validateUsername(username);
        validatePassword(password);

        String timezone = normalizeTimezone(request == null ? null : request.timezone());

        Long exists = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username));
        if (exists != null && exists > 0) {
            throw new BizException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }

        SysUser user = new SysUser();
        user.setUserId(IdGenerator.nextId("usr_"));
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRole("USER");
        user.setStatus("ACTIVE");
        user.setTimezone(timezone);
        user.setQuotaBytes(DEFAULT_QUOTA_BYTES);
        userMapper.insert(user);

        // 便于演示：注册即建默认文件工作区 + 默认知识库
        FileWorkspace workspace = new FileWorkspace();
        workspace.setWorkspaceId(IdGenerator.nextId("fws_"));
        workspace.setOwnerId(user.getUserId());
        workspace.setName("默认空间");
        workspace.setQuotaBytes(DEFAULT_QUOTA_BYTES);
        workspace.setUsedBytes(0L);
        workspaceMapper.insert(workspace);

        KbBase kbBase = new KbBase();
        kbBase.setKbId(IdGenerator.nextId("kbb_"));
        kbBase.setOwnerId(user.getUserId());
        kbBase.setName("我的知识库");
        kbBase.setDescription("注册时自动创建的默认知识库");
        kbBase.setStatus("ACTIVE");
        kbBaseMapper.insert(kbBase);

        recordAudit(user.getUserId(), "auth.register", "SYS_USER", user.getUserId(),
                Map.of("username", username));

        // 演示友好：为新用户预置最小作用域授权（KB / FILE / TASK 的 READ + WRITE，scope=*）
        ensureDefaultGrants(user.getUserId());

        return buildProfile(user);
    }

    // ---------------------------------------------------------------- 登录 / 登出

    @Transactional
    public AuthDtos.LoginResponse login(AuthDtos.LoginRequest request) {
        return login(request, null);
    }

    /**
     * 登录（带来源 IP，用于失败限流）。
     *
     * <p>安全修复（SECURITY-REVIEW H-2）：在口令比对前后接入
     * {@link LoginRateLimiter}。失败按「用户名 + 来源 IP」滑动窗口计数，
     * 达到阈值抛 {@link ErrorCode#RATE_LIMITED}（429，控制器补 Retry-After 头）；
     * 成功登录清空该键，正常用户不会被别人的失败拖累。</p>
     *
     * @param clientIp 来源地址（只信任 TCP 远端地址，不信任可伪造的 X-Forwarded-For）
     */
    @Transactional
    public AuthDtos.LoginResponse login(AuthDtos.LoginRequest request, String clientIp) {
        String username = trim(request == null ? null : request.username());
        String password = request == null ? null : request.password();
        if (username == null || password == null) {
            // 缺字段同样计入失败，避免用空密码探测
            loginRateLimiter.recordFailure(username, clientIp);
            throw new BizException(ErrorCode.INVALID_CREDENTIALS);
        }
        Long retryAfter = loginRateLimiter.retryAfterSeconds(username, clientIp);
        if (retryAfter != null) {
            throw new BizException(ErrorCode.RATE_LIMITED,
                    "登录失败次数过多，请在 " + retryAfter + " 秒后重试",
                    Math.toIntExact(Math.min(Integer.MAX_VALUE, retryAfter)),
                    "稍后重试或联系管理员重置密码", null);
        }
        SysUser user = userMapper.selectOne(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username));
        // 统一错误信息，避免暴露用户名是否存在
        if (user == null || !"ACTIVE".equals(user.getStatus())
                || !passwordEncoder.matches(password, user.getPasswordHash())) {
            loginRateLimiter.recordFailure(username, clientIp);
            throw new BizException(ErrorCode.INVALID_CREDENTIALS);
        }
        // 成功即清零，保证正常用户不会因历史失败被继续拦截
        loginRateLimiter.recordSuccess(username, clientIp);

        String rawToken = IdGenerator.nextBearerToken();
        int ttlHours = properties.getAuth() == null ? 168 : properties.getAuth().getSessionTtlHours();
        LocalDateTime expiresAt = utcNow().plusHours(ttlHours);

        AuthSession session = new AuthSession();
        session.setSessionId(IdGenerator.nextId("ses_"));
        session.setOwnerId(user.getUserId());
        session.setDeviceLabel(trim(request == null ? null : request.deviceLabel()) == null
                ? "unknown" : trim(request.deviceLabel()));
        session.setTokenHash(IdGenerator.sha256Hex(rawToken));
        session.setStatus("ACTIVE");
        session.setExpiresAt(expiresAt);
        session.setLastSeenAt(utcNow());
        sessionMapper.insert(session);

        recordAudit(user.getUserId(), "auth.login", "AUTH_SESSION", session.getSessionId(),
                Map.of("deviceLabel", session.getDeviceLabel()));

        // 懒创建默认授权：seed 用户（demo_alice / demo_bob）无需重跑 SQL 也能直接演示 Agent 写笔记链路
        ensureDefaultGrants(user.getUserId());

        return new AuthDtos.LoginResponse(rawToken, expiresAt.toInstant(ZoneOffset.UTC), buildProfile(user));
    }

    @Transactional
    public void logout() {
        String sessionId = CurrentUserContext.require().sessionId();
        sessionMapper.update(null, Wrappers.<AuthSession>lambdaUpdate()
                .eq(AuthSession::getSessionId, sessionId)
                .set(AuthSession::getStatus, "REVOKED")
                .set(AuthSession::getUpdatedAt, utcNow()));
        recordAudit(CurrentUserContext.requireUserId(), "auth.logout", "AUTH_SESSION", sessionId, Map.of());
    }

    // ---------------------------------------------------------------- 当前身份

    public AuthDtos.UserProfileView me() {
        String userId = CurrentUserContext.requireUserId();
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return buildProfile(user);
    }

    public AuthDtos.UserProfileView buildProfile(SysUser user) {
        return new AuthDtos.UserProfileView(
                user.getUserId(),
                user.getUsername(),
                user.getRole(),
                user.getTimezone(),
                user.getQuotaBytes(),
                enabledApps(user.getUserId())
        );
    }

    /** 全局应用目录叠加用户级启停（ws_app_registry 无记录视为启用） */
    private List<String> enabledApps(String ownerId) {
        Map<String, Boolean> overrides = new HashMap<>();
        List<WsAppRegistry> rows = appRegistryMapper.selectList(
                Wrappers.<WsAppRegistry>lambdaQuery().eq(WsAppRegistry::getOwnerId, ownerId));
        for (WsAppRegistry row : rows) {
            overrides.put(row.getAppKey(), !Boolean.FALSE.equals(row.getUserEnabled()));
        }
        List<String> result = new ArrayList<>();
        for (WorkspaceCatalog.AppDefinition app : WorkspaceCatalog.APPS) {
            if (overrides.getOrDefault(app.appKey(), Boolean.TRUE)) {
                result.add(app.appKey());
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- 授权

    /**
     * 演示友好的默认授权：仅在用户<b>从未有过任何授权记录</b>（任何状态，含 REVOKED）时
     * 预置 KB / FILE / TASK 的 READ + WRITE（scope=*）。
     *
     * <p>安全修复（SECURITY-REVIEW H-3）：此前的判断只看 ACTIVE 数量，
     * 用户主动撤销全部授权后再次登录会被自动重新播种，等于撤销无效、授权闸门失去
     * 最小权限含义。现在只要历史上存在过任何授权行（撤销后行仍在），就不再补发。</p>
     *
     * <p>Agent 执行写操作前仍需通过 AuthzPort 校验；高风险动作仍会生成 PENDING 审批单等待用户裁决。</p>
     */
    @Transactional
    public void ensureDefaultGrants(String ownerId) {
        // 注意：这里故意不加 status 条件——REVOKED 的历史记录也代表「用户已经做过授权决策」，
        // 不能再被登录/注册流程覆盖。否则撤销全部授权后重新登录会被悄悄恢复。
        Long anyCount = grantMapper.selectCount(Wrappers.<AuthGrant>lambdaQuery()
                .eq(AuthGrant::getOwnerId, ownerId));
        if (anyCount != null && anyCount > 0) {
            return;
        }
        insertDefaultGrant(ownerId, "KB", "READ");
        insertDefaultGrant(ownerId, "KB", "WRITE");
        insertDefaultGrant(ownerId, "FILE", "READ");
        insertDefaultGrant(ownerId, "FILE", "WRITE");
        insertDefaultGrant(ownerId, "TASK", "READ");
        insertDefaultGrant(ownerId, "TASK", "WRITE");
    }

    private void insertDefaultGrant(String ownerId, String resourceDomain, String actionScope) {
        AuthGrant grant = new AuthGrant();
        grant.setGrantId(IdGenerator.nextId("grt_"));
        grant.setOwnerId(ownerId);
        grant.setGranteeType("AGENT");
        grant.setResourceDomain(resourceDomain);
        grant.setResourceScopeRef("*");
        grant.setActionScope(actionScope);
        grant.setGrantVersion(1L);
        grant.setStatus("ACTIVE");
        grant.setExpiresAt(null);
        grantMapper.insert(grant);
    }

    public PageResponse<AuthDtos.GrantView> listGrants(String status, String cursor, Integer limit) {
        String ownerId = CurrentUserContext.requireUserId();
        List<AuthGrant> rows = grantMapper.selectList(Wrappers.<AuthGrant>lambdaQuery()
                .eq(AuthGrant::getOwnerId, ownerId)
                .eq(status != null && !status.isBlank(), AuthGrant::getStatus, status)
                .orderByDesc(AuthGrant::getCreatedAt));
        List<AuthDtos.GrantView> views = rows.stream().map(this::toGrantView).toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public AuthDtos.GrantView createGrant(AuthDtos.CreateGrantRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String ownerId = CurrentUserContext.requireUserId();
        String granteeType = requireEnum(request.granteeType(), List.of("AGENT", "TASK", "MCP"), "granteeType");
        String resourceDomain = requireEnum(request.resourceDomain(),
                List.of("KB", "FILE", "MEMORY", "PROVIDER", "EXTENSION"), "resourceDomain");
        String actionScope = requireEnum(request.actionScope(),
                List.of("READ", "WRITE", "DELETE", "EXTERNAL_SEND"), "actionScope");
        String scopeRef = trim(request.resourceScopeRef());
        if (scopeRef == null) {
            scopeRef = "*";
        }
        if ("EXTERNAL_SEND".equals(actionScope) && trim(request.destination()) == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "EXTERNAL_SEND 授权必须指定 destination");
        }

        AuthGrant grant = new AuthGrant();
        grant.setGrantId(IdGenerator.nextId("grt_"));
        grant.setOwnerId(ownerId);
        grant.setGranteeType(granteeType);
        grant.setResourceDomain(resourceDomain);
        grant.setResourceScopeRef(scopeRef);
        grant.setActionScope(actionScope);
        grant.setDestination(trim(request.destination()));
        grant.setGrantVersion(1L);
        grant.setStatus("ACTIVE");
        grant.setExpiresAt(toUtc(request.expiresAt()));
        grantMapper.insert(grant);

        recordAudit(ownerId, "auth.grant.create", "AUTH_GRANT", grant.getGrantId(),
                Map.of("resourceDomain", resourceDomain, "actionScope", actionScope, "scope", scopeRef));
        return toGrantView(grant);
    }

    @Transactional
    public AuthDtos.GrantView revokeGrant(String grantId) {
        String ownerId = CurrentUserContext.requireUserId();
        AuthGrant grant = grantMapper.selectById(grantId);
        if (grant == null || !ownerId.equals(grant.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        if ("REVOKED".equals(grant.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "授权已处于撤销状态");
        }
        long currentVersion = grant.getGrantVersion() == null ? 1L : grant.getGrantVersion();
        int updated = grantMapper.update(null, Wrappers.<AuthGrant>lambdaUpdate()
                .eq(AuthGrant::getGrantId, grantId)
                .eq(AuthGrant::getGrantVersion, currentVersion)
                .set(AuthGrant::getStatus, "REVOKED")
                .set(AuthGrant::getGrantVersion, currentVersion + 1)
                .set(AuthGrant::getUpdatedAt, utcNow()));
        if (updated != 1) {
            throw new BizException(ErrorCode.VERSION_CONFLICT);
        }
        grant.setStatus("REVOKED");
        grant.setGrantVersion(currentVersion + 1);
        recordAudit(ownerId, "auth.grant.revoke", "AUTH_GRANT", grantId, Map.of());
        return toGrantView(grant);
    }

    // ---------------------------------------------------------------- 审批

    public PageResponse<AuthDtos.ApprovalView> listApprovals(String status, String cursor, Integer limit) {
        String ownerId = CurrentUserContext.requireUserId();
        List<AuthApproval> rows = approvalMapper.selectList(Wrappers.<AuthApproval>lambdaQuery()
                .eq(AuthApproval::getOwnerId, ownerId)
                .eq(status != null && !status.isBlank(), AuthApproval::getStatus, status)
                .orderByDesc(AuthApproval::getCreatedAt));
        List<AuthDtos.ApprovalView> views = rows.stream().map(this::toApprovalView).toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public AuthDtos.ApprovalView decideApproval(String approvalId, AuthDtos.DecisionRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String ownerId = CurrentUserContext.requireUserId();
        String decision = requireEnum(request.decision(), List.of("APPROVED", "REJECTED"), "decision");

        AuthApproval approval = approvalMapper.selectById(approvalId);
        if (approval == null || !ownerId.equals(approval.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        if (!"PENDING".equals(approval.getStatus())) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批单已被裁决或已失效");
        }
        LocalDateTime now = utcNow();
        if (approval.getExpiresAt() != null && !approval.getExpiresAt().isAfter(now)) {
            approvalMapper.update(null, Wrappers.<AuthApproval>lambdaUpdate()
                    .eq(AuthApproval::getApprovalId, approvalId)
                    .eq(AuthApproval::getStatus, "PENDING")
                    .set(AuthApproval::getStatus, "EXPIRED")
                    .set(AuthApproval::getUpdatedAt, now));
            throw new BizException(ErrorCode.APPROVAL_MISMATCH, "审批单已过期");
        }

        int updated = approvalMapper.update(null, Wrappers.<AuthApproval>lambdaUpdate()
                .eq(AuthApproval::getApprovalId, approvalId)
                .eq(AuthApproval::getStatus, "PENDING")
                .set(AuthApproval::getStatus, decision)
                .set(AuthApproval::getDecidedAt, now)
                .set(AuthApproval::getUpdatedAt, now));
        if (updated != 1) {
            throw new BizException(ErrorCode.APPROVAL_MISMATCH);
        }
        approval.setStatus(decision);
        approval.setDecidedAt(now);

        Map<String, Object> meta = new HashMap<>();
        meta.put("decision", decision);
        if (request.comment() != null) {
            meta.put("comment", request.comment().length() > 200
                    ? request.comment().substring(0, 200) : request.comment());
        }
        recordAudit(ownerId, "auth.approval.decision", "AUTH_APPROVAL", approvalId, meta);
        return toApprovalView(approval);
    }

    // ---------------------------------------------------------------- 内部工具

    private AuthDtos.GrantView toGrantView(AuthGrant grant) {
        return new AuthDtos.GrantView(
                grant.getGrantId(),
                grant.getResourceDomain(),
                grant.getResourceScopeRef(),
                grant.getActionScope(),
                grant.getDestination(),
                grant.getGrantVersion(),
                grant.getStatus(),
                grant.getExpiresAt() == null ? null : grant.getExpiresAt().toInstant(ZoneOffset.UTC)
        );
    }

    private AuthDtos.ApprovalView toApprovalView(AuthApproval approval) {
        return new AuthDtos.ApprovalView(
                approval.getApprovalId(),
                approval.getActionType(),
                approval.getTargetId(),
                approval.getTargetVersion(),
                approval.getDestination(),
                approval.getCanonicalParamsHash(),
                approval.getImpactSummary(),
                approval.getStatus(),
                approval.getExpiresAt() == null ? null : approval.getExpiresAt().toInstant(ZoneOffset.UTC),
                approval.getTaskRunId(),
                approval.getStepId(),
                approval.getCreatedAt() == null ? null : approval.getCreatedAt().toInstant(ZoneOffset.UTC)
        );
    }

    private void recordAudit(String ownerId, String action, String targetType, String targetId,
                             Map<String, Object> meta) {
        try {
            auditPort.recordEvent(new AuditPort.AuditCommand(
                    ownerId, "USER", ownerId, "auth", action, targetType, targetId,
                    "ALLOW", null, meta, null, null));
        } catch (RuntimeException ignored) {
            // 审计失败不应阻断主流程（P0 演示可观测性优先）
        }
    }

    static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String requireEnum(String value, List<String> allowed, String field) {
        String normalized = trim(value);
        if (normalized == null || allowed.stream().noneMatch(a -> a.equalsIgnoreCase(normalized))) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    field + " 必须是 " + String.join(" / ", allowed));
        }
        return normalized.toUpperCase();
    }

    static LocalDateTime toUtc(OffsetDateTime value) {
        return value == null ? null : value.toInstant().atZone(ZoneOffset.UTC).toLocalDateTime();
    }

    private void validateUsername(String username) {
        if (username == null || username.length() < 3 || username.length() > 64) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "用户名长度需在 3~64 个字符之间");
        }
    }

    private void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "密码长度需在 8~128 个字符之间");
        }
    }

    private String normalizeTimezone(String timezone) {
        String candidate = trim(timezone);
        if (candidate == null) {
            return "Asia/Shanghai";
        }
        try {
            ZoneId.of(candidate);
            return candidate;
        } catch (RuntimeException ex) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "无效的时区标识: " + candidate);
        }
    }

    /** 便于其他模块复用：按 session 过期时间保留到 3 位毫秒精度 */
    static LocalDateTime plusHoursTruncated(LocalDateTime base, int hours) {
        return base.plus(hours, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
    }
}
