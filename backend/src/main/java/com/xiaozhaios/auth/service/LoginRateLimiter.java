package com.xiaozhaios.auth.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录失败滑动窗口限流（内存实现，零新依赖）。
 *
 * <p>安全背景（SECURITY-REVIEW H-2）：登录接口此前只做 BCrypt 比对，没有任何失败节流，
 * 攻击者可对单个账号无限次尝试口令。本类按 <b>用户名 + 来源 IP</b> 维度统计失败时间戳：
 * 窗口内失败次数达到阈值后返回 429 + Retry-After；登录成功会清空该键，正常用户不会因为
 * 别人输错而被锁定（不同用户名 / 不同来源 IP 互不影响）。</p>
 *
 * <p>实现要点：</p>
 * <ul>
 *   <li>滑动窗口：每键保存最近 {@code maxFailures} 次失败的时间戳，过期条目惰性清理；</li>
 *   <li>成功即清零：避免「密码对了却因历史失败被拦」；</li>
 *   <li>内存有界：键数量超过上限时清理已过期的键，避免被海量随机用户名打爆内存；</li>
 *   <li>阈值可配置：{@code xiaozhai.auth.login-rate-limit.max-failures} /
 *       {@code window-seconds}，{@code max-failures <= 0} 表示关闭限流。</li>
 * </ul>
 */
@Component
public class LoginRateLimiter {

    /** 默认窗口内允许的最大失败次数（超过即 429）。 */
    private static final int DEFAULT_MAX_FAILURES = 10;
    /** 默认滑动窗口长度：15 分钟。 */
    private static final long DEFAULT_WINDOW_SECONDS = 900L;
    /** 内存中最多保留的限流键数量（超限时清理过期键）。 */
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final int maxFailures;
    private final long windowMillis;
    private final int maxTrackedKeys;
    private final Clock clock;

    /** 键 = 规范化用户名 + '|' + 来源 IP，值为最近失败时间戳（毫秒，升序）。 */
    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();

    @Autowired
    public LoginRateLimiter(
            @Value("${xiaozhai.auth.login-rate-limit.max-failures:10}") int maxFailures,
            @Value("${xiaozhai.auth.login-rate-limit.window-seconds:900}") long windowSeconds) {
        this(maxFailures, windowSeconds, Clock.systemUTC(), MAX_TRACKED_KEYS);
    }

    /** 测试可注入固定时钟与更小的键上限。 */
    public LoginRateLimiter(int maxFailures, long windowSeconds, Clock clock) {
        this(maxFailures, windowSeconds, clock, MAX_TRACKED_KEYS);
    }

    LoginRateLimiter(int maxFailures, long windowSeconds, Clock clock, int maxTrackedKeys) {
        this.maxFailures = maxFailures;
        this.windowMillis = Math.max(1L, windowSeconds) * 1000L;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.maxTrackedKeys = Math.max(1, maxTrackedKeys);
    }

    /**
     * 判断当前是否已被限流。
     *
     * @return null 表示允许尝试；非 null 表示需要等待的秒数（Retry-After）
     */
    public Long retryAfterSeconds(String username, String clientIp) {
        if (!enabled()) {
            return null;
        }
        String key = key(username, clientIp);
        Deque<Long> deque = failures.get(key);
        if (deque == null) {
            return null;
        }
        long now = clock.millis();
        synchronized (deque) {
            prune(deque, now);
            if (deque.isEmpty()) {
                failures.remove(key, deque);
                return null;
            }
            if (deque.size() < maxFailures) {
                return null;
            }
            long waitMillis = deque.peekFirst() + windowMillis - now;
            // 向上取整到秒，至少 1 秒，保证 Retry-After 是有意义的正整数
            return Math.max(1L, (waitMillis + 999L) / 1000L);
        }
    }

    /** 记录一次登录失败（用户名不存在也会计数，避免通过限流行为枚举账号）。 */
    public void recordFailure(String username, String clientIp) {
        if (!enabled()) {
            return;
        }
        String key = key(username, clientIp);
        long now = clock.millis();
        failures.compute(key, (k, existing) -> {
            Deque<Long> deque = existing == null ? new ArrayDeque<>() : existing;
            synchronized (deque) {
                prune(deque, now);
                deque.addLast(now);
                // 只保留最近 maxFailures 次失败，更早的失败不影响「是否达到阈值」
                while (deque.size() > maxFailures) {
                    deque.removeFirst();
                }
            }
            return deque;
        });
        if (failures.size() > maxTrackedKeys) {
            evictStale(now);
        }
    }

    /** 登录成功：清空该键的失败历史，正常用户不会被历史失败继续惩罚。 */
    public void recordSuccess(String username, String clientIp) {
        failures.remove(key(username, clientIp));
    }

    /** 供运维/测试观察当前被跟踪的键数量。 */
    public int trackedKeys() {
        return failures.size();
    }

    private boolean enabled() {
        return maxFailures > 0;
    }

    private void prune(Deque<Long> deque, long now) {
        long cutoff = now - windowMillis;
        while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
            deque.removeFirst();
        }
    }

    private void evictStale(long now) {
        for (Map.Entry<String, Deque<Long>> entry : failures.entrySet()) {
            Deque<Long> deque = entry.getValue();
            synchronized (deque) {
                prune(deque, now);
                if (deque.isEmpty()) {
                    failures.remove(entry.getKey(), deque);
                }
            }
        }
    }

    private static String key(String username, String clientIp) {
        String user = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String ip = clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim();
        return user + '|' + ip;
    }
}
