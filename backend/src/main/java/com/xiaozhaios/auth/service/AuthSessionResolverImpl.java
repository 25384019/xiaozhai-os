package com.xiaozhaios.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.auth.entity.AuthSession;
import com.xiaozhaios.auth.entity.SysUser;
import com.xiaozhaios.auth.mapper.AuthSessionMapper;
import com.xiaozhaios.auth.mapper.SysUserMapper;
import com.xiaozhaios.kernel.security.CurrentUser;
import com.xiaozhaios.kernel.security.TokenSessionResolver;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * 数据库会话解析器：由 kernel SecurityConfig 的 @ConditionalOnMissingBean 空实现自动替换为真实实现。
 * 只按 token_hash 命中 ACTIVE 且未过期的会话，并回填 username / role / timezone。
 */
@Service
public class AuthSessionResolverImpl implements TokenSessionResolver {

    /** last_seen_at 写放大节流窗口 */
    private static final long LAST_SEEN_THROTTLE_SECONDS = 60L;

    private final AuthSessionMapper sessionMapper;
    private final SysUserMapper userMapper;

    public AuthSessionResolverImpl(AuthSessionMapper sessionMapper, SysUserMapper userMapper) {
        this.sessionMapper = sessionMapper;
        this.userMapper = userMapper;
    }

    @Override
    public Optional<CurrentUser> resolveByTokenHash(String tokenHash) {
        if (tokenHash == null || tokenHash.isBlank()) {
            return Optional.empty();
        }
        AuthSession session = sessionMapper.selectOne(Wrappers.<AuthSession>lambdaQuery()
                .eq(AuthSession::getTokenHash, tokenHash));
        if (session == null || !"ACTIVE".equals(session.getStatus()) || session.getExpiresAt() == null) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (!session.getExpiresAt().isAfter(now)) {
            return Optional.empty();
        }
        SysUser user = userMapper.selectById(session.getOwnerId());
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            return Optional.empty();
        }

        // 刷新最近活跃时间（节流，避免每个请求都写库）
        if (session.getLastSeenAt() == null
                || session.getLastSeenAt().isBefore(now.minusSeconds(LAST_SEEN_THROTTLE_SECONDS))) {
            sessionMapper.update(null, Wrappers.<AuthSession>lambdaUpdate()
                    .eq(AuthSession::getSessionId, session.getSessionId())
                    .set(AuthSession::getLastSeenAt, now));
        }

        return Optional.of(new CurrentUser(
                user.getUserId(),
                user.getUsername(),
                user.getRole(),
                session.getSessionId(),
                user.getTimezone()
        ));
    }
}
