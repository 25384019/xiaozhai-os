package com.xiaozhaios.auth;

import com.xiaozhaios.auth.controller.AuthController;
import com.xiaozhaios.auth.dto.AuthDtos;
import com.xiaozhaios.auth.service.AuthService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录限流的 HTTP 契约测试（SECURITY-REVIEW H-2）：
 * 超限时异常必须是 429 语义，且响应带 Retry-After 头；同时确认来源 IP 被下传给限流器。
 */
@ExtendWith(MockitoExtension.class)
class AuthLoginRateLimitContractTest {

    @Mock
    private AuthService authService;

    @Test
    void rateLimitedLoginSetsRetryAfterHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(authService.login(any(), eq("203.0.113.7"))).thenThrow(
                new BizException(ErrorCode.RATE_LIMITED, "登录失败次数过多", 42, "稍后重试", null));

        AuthController controller = new AuthController(authService);
        BizException ex = assertThrows(BizException.class,
                () -> controller.login(new AuthDtos.LoginRequest("demo_alice", "bad", null),
                        request, response));

        assertEquals(ErrorCode.RATE_LIMITED, ex.getErrorCode());
        assertEquals(429, ErrorCode.RATE_LIMITED.getHttpStatus().value());
        assertEquals("42", response.getHeader("Retry-After"), "429 必须带 Retry-After 头");
        verify(authService).login(any(), eq("203.0.113.7"));
    }

    @Test
    void successfulLoginDoesNotSetRetryAfter() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(authService.login(any(), eq("203.0.113.7"))).thenReturn(
                new AuthDtos.LoginResponse("token", java.time.Instant.now(), null));

        AuthController controller = new AuthController(authService);
        controller.login(new AuthDtos.LoginRequest("demo_alice", "Password123!", null), request, response);

        assertEquals(null, response.getHeader("Retry-After"));
    }
}
