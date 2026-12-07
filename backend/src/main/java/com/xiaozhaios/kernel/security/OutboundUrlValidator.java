package com.xiaozhaios.kernel.security;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

/**
 * Outbound SSRF validator.
 * Blocks non-HTTP(S) schemes, loopback, link-local, metadata, and private RFC1918/ULA addresses by default.
 * Explicit hostnames/IPs listed in xiaozhai.security.outbound.allowlist are permitted.
 */
@Component
public class OutboundUrlValidator {

    private final XiaoZhaiProperties properties;

    public OutboundUrlValidator(XiaoZhaiProperties properties) {
        this.properties = properties;
    }

    public URI validateAndNormalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "目标 URL 不能为空");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "目标 URL 格式非法");
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "仅允许 http/https 协议的出站请求");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "目标 URL 缺少合法主机名");
        }

        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (isAllowlisted(normalizedHost)) {
            return uri;
        }

        if ("localhost".equals(normalizedHost) || normalizedHost.endsWith(".localhost") || normalizedHost.endsWith(".local")) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "禁止访问本机回环或局域网域名: " + host);
        }

        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "无法解析目标主机: " + host);
        }

        for (InetAddress addr : addresses) {
            if (isBlockedAddress(addr)) {
                throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "禁止访问回环、保留或内网地址: " + host);
            }
        }
        return uri;
    }

    private boolean isAllowlisted(String normalizedHost) {
        List<String> allowlist = properties.getSecurity().getOutbound().getAllowlist();
        if (allowlist == null || allowlist.isEmpty()) {
            return false;
        }
        for (String entry : allowlist) {
            if (entry != null && normalizedHost.equals(entry.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private boolean isBlockedAddress(InetAddress addr) {
        if (addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        if (addr instanceof Inet4Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (Metadata), 192.0.0.0/24, 198.18.0.0/15
            if (b0 == 0) return true;
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return true;
            if (b0 == 169 && b1 == 254) return true;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;
        } else if (addr instanceof Inet6Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            // fc00::/7 Unique Local Address
            if ((b0 & 0xFE) == 0xFC) return true;
        }
        return false;
    }
}
