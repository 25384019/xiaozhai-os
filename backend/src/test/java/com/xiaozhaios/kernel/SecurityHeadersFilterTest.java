package com.xiaozhaios.kernel;

import com.xiaozhaios.kernel.web.SecurityHeadersFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 基础安全响应头过滤器单测（SECURITY-REVIEW M-10）。
 */
class SecurityHeadersFilterTest {

    private final SecurityHeadersFilter filter = new SecurityHeadersFilter();

    @Test
    void addsBaselineHeadersOnPlainHttp() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/sys/health");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
        assertEquals("DENY", response.getHeader("X-Frame-Options"));
        String csp = response.getHeader("Content-Security-Policy");
        assertNotNull(csp, "必须下发基础 CSP");
        assertTrue(csp.contains("frame-ancestors 'none'"), "CSP 必须禁止被嵌套");
        assertTrue(csp.contains("object-src 'none'"));
        assertTrue(csp.contains("'unsafe-inline'"), "必须允许现有前端内联样式，避免破坏渲染");
        assertNull(response.getHeader("Strict-Transport-Security"),
                "HTTP 请求不得下发 HSTS，避免开发环境被浏览器永久锁死");
    }

    @Test
    void addsHstsOnlyForHttps() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/sys/health");
        request.setSecure(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        String hsts = response.getHeader("Strict-Transport-Security");
        assertNotNull(hsts, "HTTPS 请求必须下发 HSTS");
        assertTrue(hsts.contains("max-age="));
    }

    @Test
    void honoursForwardedProtoFromTrustedProxy() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/sys/health");
        request.addHeader("X-Forwarded-Proto", "https");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertNotNull(response.getHeader("Strict-Transport-Security"));
    }
}
