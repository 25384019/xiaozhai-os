package com.xiaozhaios.auth;

import com.xiaozhaios.auth.service.LoginRateLimiter;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 登录失败限流单测（SECURITY-REVIEW H-2）。
 *
 * <p>验证点：达到阈值后返回 Retry-After；窗口滑过后自动放行；成功登录清零；
 * 不同用户名 / 不同来源 IP 互不影响（不得锁定正常用户）；关闭开关时不限流。</p>
 */
class LoginRateLimiterTest {

    private static final String USER = "demo_alice";
    private static final String IP = "203.0.113.7";

    @Test
    void blocksAfterThresholdWithRetryAfter() {
        MutableClock clock = new MutableClock();
        LoginRateLimiter limiter = new LoginRateLimiter(3, 300, clock);

        assertNull(limiter.retryAfterSeconds(USER, IP));
        limiter.recordFailure(USER, IP);
        limiter.recordFailure(USER, IP);
        assertNull(limiter.retryAfterSeconds(USER, IP), "未达阈值不应限流");

        limiter.recordFailure(USER, IP);
        Long retryAfter = limiter.retryAfterSeconds(USER, IP);
        assertNotNull(retryAfter, "达到阈值后必须限流");
        assertTrue(retryAfter > 0 && retryAfter <= 300, "Retry-After 应在剩余窗口内");
    }

    @Test
    void allowsAgainAfterWindowSlides() {
        MutableClock clock = new MutableClock();
        LoginRateLimiter limiter = new LoginRateLimiter(2, 60, clock);
        limiter.recordFailure(USER, IP);
        clock.advance(Duration.ofSeconds(30));
        limiter.recordFailure(USER, IP);
        assertNotNull(limiter.retryAfterSeconds(USER, IP));

        // 窗口滑过后（第一、二次失败都过期）应恢复可用
        clock.advance(Duration.ofSeconds(31));
        assertNull(limiter.retryAfterSeconds(USER, IP));
    }

    @Test
    void successClearsFailureHistory() {
        MutableClock clock = new MutableClock();
        LoginRateLimiter limiter = new LoginRateLimiter(2, 300, clock);
        limiter.recordFailure(USER, IP);
        limiter.recordSuccess(USER, IP);
        assertNull(limiter.retryAfterSeconds(USER, IP));
        assertEquals(0, limiter.trackedKeys(), "成功登录后不应残留该键");

        // 清零后重新计数，不会因为一次历史失败就直接被拦
        limiter.recordFailure(USER, IP);
        assertNull(limiter.retryAfterSeconds(USER, IP));
    }

    @Test
    void otherUsersAndIpsAreNotAffected() {
        MutableClock clock = new MutableClock();
        LoginRateLimiter limiter = new LoginRateLimiter(2, 300, clock);
        limiter.recordFailure(USER, IP);
        limiter.recordFailure(USER, IP);
        assertNotNull(limiter.retryAfterSeconds(USER, IP));

        // 同一用户名来自另一个 IP 不应被锁
        assertNull(limiter.retryAfterSeconds(USER, "198.51.100.9"));
        // 同一 IP 的其他用户名不应被锁
        assertNull(limiter.retryAfterSeconds("demo_bob", IP));
        // 大小写/空格归一化后仍命中同一键
        assertNotNull(limiter.retryAfterSeconds(" Demo_Alice ", IP));
    }

    @Test
    void disabledWhenThresholdNonPositive() {
        LoginRateLimiter limiter = new LoginRateLimiter(0, 300, new MutableClock());
        for (int i = 0; i < 50; i++) {
            limiter.recordFailure(USER, IP);
        }
        assertNull(limiter.retryAfterSeconds(USER, IP), "max-failures<=0 表示关闭限流");
    }

    /** 可手动推进的时钟，避免测试里 sleep。 */
    private static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
