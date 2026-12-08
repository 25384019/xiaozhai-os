package com.xiaozhaios.mcp;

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
 * MCP 端点地址守卫：<b>只允许本机/内网</b>。
 *
 * <p>为什么不复用 {@code OutboundUrlValidator}：那个校验器的目的是"禁止出站到内网"
 * （防 SSRF 打内网元数据），而 MCP 服务端按设计就是<b>本地 sidecar / 内网服务</b>，
 * 因此判定口径正好相反。这里独立实现，规则更窄：</p>
 * <ol>
 *   <li>只允许 http/https；</li>
 *   <li>主机名允许：{@code localhost}、{@code 127.0.0.0/8}、{@code ::1}、
 *       私有网段（10/8、172.16/12、192.168/16、fc00::/7）；</li>
 *   <li>显式白名单（{@code xiaozhai.mcp.allowlist}）可用于真实内网域名；</li>
 *   <li><b>一律拒绝</b>：0.0.0.0/8、169.254/16（云元数据）、100.64/10（CGNAT）、
 *       组播、以及公网地址——MCP 端点不应该是公网服务。</li>
 * </ol>
 *
 * <p>DNS 重绑定防护：对主机名解析出的<b>全部</b>地址做判定，任一地址落在拒绝集合即拒绝，
 * 不允许"一条解析结果合法"就放行（否则可被解析轮换绕过）。</p>
 */
@Component
public class McpEndpointGuard {

    private final McpProperties properties;

    public McpEndpointGuard(McpProperties properties) {
        this.properties = properties;
    }

    /**
     * 校验并返回规范化 URI。
     *
     * @throws BizException 地址不在允许范围内（{@link ErrorCode#OUTBOUND_URL_BLOCKED}）
     */
    public URI validateAndNormalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw policy("MCP 服务地址不能为空");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw policy("MCP 服务地址格式非法: " + rawUrl);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw policy("MCP 端点仅允许 http/https，实际: " + scheme);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw policy("MCP 服务地址缺少合法主机名: " + rawUrl);
        }
        String normalizedHost = host.trim().toLowerCase(Locale.ROOT);
        if (isAllowlisted(normalizedHost)) {
            return uri;
        }
        if ("localhost".equals(normalizedHost)) {
            return uri;
        }
        // 字面量 IP 直接用 InetAddress.getByName（不做 DNS）
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw policy("无法解析 MCP 主机: " + host);
        }
        if (addresses.length == 0) {
            throw policy("MCP 主机无任何解析结果: " + host);
        }
        for (InetAddress address : addresses) {
            if (!isInternalAddress(address)) {
                throw policy("MCP 端点只允许本机或内网地址，拒绝: " + host
                        + " -> " + address.getHostAddress());
            }
        }
        return uri;
    }

    private boolean isAllowlisted(String normalizedHost) {
        List<String> allowlist = properties.getAllowlist();
        if (allowlist == null) {
            return false;
        }
        for (String entry : allowlist) {
            if (entry != null && normalizedHost.equals(entry.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否属于"允许的内网地址"。
     *
     * @return true = loopback 或 RFC1918/ULA 私有网段；false = 其余（含公网/元数据/组播）
     */
    static boolean isInternalAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()) {
            // 0.0.0.0、组播、169.254（含云元数据）全部拒绝
            return false;
        }
        if (address.isLoopbackAddress()) {
            return true;
        }
        if (address instanceof Inet4Address) {
            byte[] b = address.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            if (b0 == 10) {
                return true;
            }
            if (b0 == 172 && b1 >= 16 && b1 <= 31) {
                return true;
            }
            if (b0 == 192 && b1 == 168) {
                return true;
            }
            // 100.64/10 CGNAT 既不是私网也不是公网，MCP 不应使用，拒绝
            return false;
        }
        if (address instanceof Inet6Address) {
            byte[] b = address.getAddress();
            int b0 = b[0] & 0xFF;
            // fc00::/7 Unique Local Address
            return (b0 & 0xFE) == 0xFC;
        }
        return false;
    }

    private static BizException policy(String message) {
        return new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, message);
    }
}