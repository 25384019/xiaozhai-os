package com.xiaozhaios.kernel.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 基础安全响应头过滤器（SECURITY-REVIEW M-10）。
 *
 * <p>此前所有响应都缺少安全头，浏览器会按内容嗅探类型、允许被 iframe 嵌套、把 Referer
 * 带到外站。本过滤器统一补齐：</p>
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff} —— 禁止 MIME 嗅探（与上传回放防护互为纵深）；</li>
 *   <li>{@code X-Frame-Options: DENY} + CSP {@code frame-ancestors 'none'} —— 防点击劫持；</li>
 *   <li>{@code Referrer-Policy: no-referrer} —— 不向第三方泄露来源 URL；</li>
 *   <li>基础 CSP —— 只允许同源脚本，样式额外放开 {@code 'unsafe-inline'}
 *       （现有前端使用内联样式，避免破坏渲染），禁止 object/嵌套；</li>
 *   <li>{@code Strict-Transport-Security} —— <b>只在 HTTPS 请求上添加</b>，避免 HTTP 开发环境
 *       被浏览器缓存 HSTS 后无法回退。</li>
 * </ul>
 *
 * <p>注意：本服务只提供 JSON API，CSP 主要作为纵深防御；真正的页面 CSP 应由前端静态站点
 * 的 Web 服务器/反向代理下发。若部署在同源反代下，本头的 {@code default-src 'self'} 不会
 * 阻断同源静态资源。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    /** 基础 CSP：同源脚本 + 允许内联样式（现有前端），禁止插件/嵌套。 */
    public static final String CONTENT_SECURITY_POLICY = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self' 'unsafe-inline'",
            "img-src 'self' data: blob:",
            "media-src 'self' blob:",
            "font-src 'self' data:",
            "connect-src 'self'",
            "object-src 'none'",
            "frame-ancestors 'none'",
            "base-uri 'self'",
            "form-action 'self'"
    );

    public static final String HSTS_VALUE = "max-age=31536000; includeSubDomains";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        if (isHttps(request)) {
            response.setHeader("Strict-Transport-Security", HSTS_VALUE);
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 判断请求是否走 HTTPS。反代终止 TLS 时由容器/代理设置 {@code X-Forwarded-Proto}，
     * 这里只在明确为 https 时加 HSTS，避免 http 环境误发。
     */
    private boolean isHttps(HttpServletRequest request) {
        if (request.isSecure()) {
            return true;
        }
        String forwardedProto = request.getHeader("X-Forwarded-Proto");
        return forwardedProto != null && "https".equalsIgnoreCase(forwardedProto.trim());
    }
}
