package com.xiaozhaios.kernel.security;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.security.Security;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Outbound SSRF validator.
 *
 * <p>Blocks non-HTTP(S) schemes, loopback, link-local, site-local, multicast, metadata
 * (169.254.0.0/16), CGNAT (100.64.0.0/10) and IPv6 ULA addresses by default.</p>
 *
 * <h2>APP_OUTBOUND_ALLOWLIST semantics (backward-compatible, documented)</h2>
 * <ul>
 *   <li>A plain entry (e.g. {@code api.openai.com}) only marks the host as <b>explicitly
 *       configured</b>. It <b>still</b> goes through the address-legality check: private /
 *       loopback / metadata addresses remain rejected for that host.</li>
 *   <li>To explicitly permit a host that resolves to a private/loopback/metadata address
 *       (e.g. a self-hosted model used only inside the deployment), prefix it with
 *       {@code private:}, for example {@code APP_OUTBOUND_ALLOWLIST=private:localhost}.
 *       The same effect is available programmatically through
 *       {@link XiaoZhaiProperties.Security.Outbound#getPrivateAllowlist()}.</li>
 * </ul>
 *
 * <h2>DNS-rebinding mitigation（部分缓解，仍属遗留风险）</h2>
 * <p><b>已做到</b>：主机在本方法内解析，并对<b>每一个</b>解析地址做合法性校验；allowlist
 * 命中不再跳过地址校验；调用方必须禁用重定向（provider 客户端用 {@code Redirect.NEVER}）。</p>
 * <p><b>未能闭环</b>：本工程的 provider 使用 JDK {@code java.net.http.HttpClient}，它在真正
 * 建立连接时会<b>再次解析</b>域名，且 JDK 17 的公开 API 无法注入自定义 DNS 解析器、也无法在
 * 连接后读取对端 socket 地址做二次校验。因此「校验与连接之间的 DNS rebinding 窗口」在
 * {@code java.net.http} 下仍然存在，本类<strong>不能</strong>宣称已完全修复该 TOCTOU。
 * 真正闭环需要把连接层改为「用已校验 IP 直连（保留 Host/SNI）」的自实现，属后续工作。</p>
 * <p><b>刻意不降低正地址缓存 TTL</b>：见下方静态块注释——把 {@code networkaddress.cache.ttl}
 * 调小反而会引入新的未校验解析窗口。</p>
 */
@Component
public class OutboundUrlValidator {

    private static final Logger log = LoggerFactory.getLogger(OutboundUrlValidator.class);

    /** Prefix that marks an allowlist entry as permitted to resolve to a private address. */
    private static final String PRIVATE_PREFIX = "private:";

    static {
        try {
            // 语义纠正（M-2 收尾）：本项**不是** DNS rebinding 防护，历史上把它写成
            // 「缩小 rebinding 窗口」是错误理解。真正的 rebinding 防护要求「用已校验的
            // IP 直连」或「连接后核对对端地址」，而 JDK17 的 java.net.http 两者都做不到
            // （见类注释，属遗留风险）。
            //
            // 恰恰相反：默认的「正地址永久缓存」反而更安全——攻击者在校验之后改 DNS，
            // 只要该域名已被缓存，连接仍会命中已校验过的公网 IP，无法被改写到内网。
            // 而把它调成 60s 会让缓存过期后重新解析，**凭空打开一个新的未校验窗口**。
            // 因此这里**刻意不设置** networkaddress.cache.ttl（保留 JVM 默认值）。
            // 只保留负缓存 TTL（解析失败的短暂缓存），这与 rebinding 无关，仅避免反复
            // 对不存在的主机做 DNS 查询。
            if (Security.getProperty("networkaddress.cache.negative.ttl") == null) {
                Security.setProperty("networkaddress.cache.negative.ttl", "10");
            }
        } catch (RuntimeException ignored) {
            // 受限运行环境（自定义 SecurityManager）下设置失败不应影响主流程
        }
    }

    private final XiaoZhaiProperties properties;

    public OutboundUrlValidator(XiaoZhaiProperties properties) {
        this.properties = properties;
        warnAboutNonPublicAllowlistEntries();
    }

    /**
     * 启动期提示（M-2 收尾，第 5 项）：allowlist 语义变更后，老部署里像
     * {@code APP_OUTBOUND_ALLOWLIST=ollama} 这种「指向本机/内网服务」的普通条目会被
     * 地址校验直接拒绝，且旧版本是放行的——升级后突然被阻断却没有解释。
     *
     * <p>这里在<b>启动时</b>把这类条目挑出来打 WARN，提示改用 {@code private:} 前缀，
     * 但<b>绝不阻断启动</b>（是否真的放行私网是运维的安全决策，不做隐式放开）。</p>
     *
     * <p>判定口径：条目不是 {@code private:} 前缀、且解析后含任一非公网地址（私网/回环/
     * 元数据/CGNAT 等），即视为「升级后会失效、需要显式声明 private:」。无法解析主机的
     * 条目直接跳过（那是另一类配错，不在这里吵）。</p>
     */
    private void warnAboutNonPublicAllowlistEntries() {
        try {
            List<String> suspects = nonPublicAllowlistEntries();
            if (!suspects.isEmpty()) {
                log.warn("APP_OUTBOUND_ALLOWLIST 中有条目解析到非公网地址，升级后会被 SSRF 地址校验拒绝：{}。"
                                + "这是 allowlist 语义收紧（普通条目不再跳过地址校验）导致的破坏性变更。"
                                + "如确需放行这些内网/本机主机，请改用 private: 前缀显式声明，"
                                + "例如 APP_OUTBOUND_ALLOWLIST=private:{}（元数据 169.254.0.0/16、"
                                + "any-local 0.0.0.0/8、CGNAT 等地址即使 private: 也不放行）。本次仅告警，不阻断启动。",
                        suspects, suspects.get(0));
            }
        } catch (RuntimeException ignored) {
            // 启动期提示不应影响主流程
        }
    }

    /**
     * 找出 allowlist 中「非 private: 前缀、但解析到非公网地址」的条目。
     *
     * <p>公开可见，便于单测直接断言（不需要捕获日志），且纯函数无副作用。</p>
     */
    public List<String> nonPublicAllowlistEntries() {
        List<String> allowlist = properties.getSecurity().getOutbound().getAllowlist();
        List<String> suspects = new ArrayList<>();
        if (allowlist == null || allowlist.isEmpty()) {
            return suspects;
        }
        for (String entry : allowlist) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String trimmed = entry.trim();
            // 已显式声明 private: 的，正是推荐写法，不提示
            if (trimmed.toLowerCase(Locale.ROOT).startsWith(PRIVATE_PREFIX)) {
                continue;
            }
            String hostOnly = stripSchemeAndPort(trimmed);
            if (hostOnly.isEmpty()) {
                continue;
            }
            InetAddress[] resolved;
            try {
                resolved = InetAddress.getAllByName(hostOnly);
            } catch (Exception ignored) {
                // 解析不了不在这里吵（属另一类配置错误）
                continue;
            }
            for (InetAddress addr : resolved) {
                if (isBlockedAddress(addr, false)) {
                    suspects.add(trimmed);
                    break;
                }
            }
        }
        return suspects;
    }

    /** 从 allowlist 条目里取出纯主机名（去掉 scheme 与端口），用于启动期探测。 */
    private static String stripSchemeAndPort(String entry) {
        String s = entry;
        int schemeIdx = s.indexOf("://");
        if (schemeIdx >= 0) {
            s = s.substring(schemeIdx + 3);
        }
        // 去掉 path/query
        int slash = s.indexOf('/');
        if (slash >= 0) {
            s = s.substring(0, slash);
        }
        // 去掉 userinfo
        int at = s.indexOf('@');
        if (at >= 0) {
            s = s.substring(at + 1);
        }
        // 去掉端口（注意 IPv6 字面量用 [ ] 包裹）
        if (s.startsWith("[")) {
            int close = s.indexOf(']');
            if (close > 0) {
                s = s.substring(1, close);
            }
        } else {
            int colon = s.indexOf(':');
            if (colon >= 0) {
                s = s.substring(0, colon);
            }
        }
        return s.trim();
    }

    /**
     * 校验并返回规范化 URI。
     *
     * <p><b>不要</b>以为这里返回后连接就一定是安全的：JDK {@code java.net.http.HttpClient}
     * 会在连接时**重新解析**域名，因此校验与连接之间的 rebinding 窗口仍然存在（见类注释，
     * 属遗留风险）。本方法只保证「此刻解析出的每个地址都合法」且「拒绝歧义数字表示」。</p>
     */
    public URI validateAndNormalize(String rawUrl) {
        return validateInternal(rawUrl);
    }

    private URI validateInternal(String rawUrl) {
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
        // Allowlist no longer short-circuits: a listed host is still address-checked below.
        boolean allowlisted = isAllowlisted(normalizedHost);
        boolean privateAllowed = isPrivateAllowlisted(normalizedHost);

        // Ambiguous numeric notations (decimal/hex/octal integer forms of IPv4) are never
        // accepted, even when allowlisted: they are a classic SSRF/binding bypass.
        if (looksLikeAmbiguousNumericHost(normalizedHost)) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED,
                    "禁止使用十进制/十六进制等歧义 IP 表示: " + host);
        }

        if (isLocalHostName(normalizedHost) && !privateAllowed) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED,
                    "禁止访问本机回环或局域网域名: " + host + "（如确需私网请使用 private: 前缀显式声明）");
        }

        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "无法解析目标主机: " + host);
        }
        if (addresses.length == 0) {
            throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED, "目标主机未解析出任何地址: " + host);
        }
        for (InetAddress addr : addresses) {
            if (isBlockedAddress(addr, privateAllowed)) {
                String hint;
                if (privateAllowed) {
                    // 已用 private: 声明却仍被拒：只可能是元数据/any-local/链路本地这类
                    // 「private: 也不放开」的地址。原文案在这里说反了（还让人去加 private:）。
                    hint = "（元数据 169.254.0.0/16、any-local 0.0.0.0/8、CGNAT 等地址即使使用 private: 声明也永不放行）";
                } else if (allowlisted) {
                    hint = "（allowlist 只表示显式主机，仍需地址校验；如确需私网请用 private: 前缀）";
                } else {
                    hint = "";
                }
                throw new BizException(ErrorCode.OUTBOUND_URL_BLOCKED,
                        "禁止访问回环、私网、保留或元数据地址: " + host + hint);
            }
        }
        // 校验通过；只返回规范化 URI。JDK java.net.http 连接时会再次解析，窗口仍在。
        return uri;
    }

    private boolean isAllowlisted(String normalizedHost) {
        List<String> allowlist = properties.getSecurity().getOutbound().getAllowlist();
        if (allowlist == null || allowlist.isEmpty()) {
            return false;
        }
        for (String entry : allowlist) {
            if (entry == null) {
                continue;
            }
            String normalizedEntry = entry.trim().toLowerCase(Locale.ROOT);
            if (normalizedEntry.startsWith(PRIVATE_PREFIX)) {
                normalizedEntry = normalizedEntry.substring(PRIVATE_PREFIX.length());
            }
            if (normalizedEntry.equals(normalizedHost)) {
                return true;
            }
        }
        return false;
    }

    private boolean isPrivateAllowlisted(String normalizedHost) {
        List<String> privateAllowlist = properties.getSecurity().getOutbound().getPrivateAllowlist();
        if (privateAllowlist != null) {
            for (String entry : privateAllowlist) {
                if (entry != null && entry.trim().toLowerCase(Locale.ROOT).equals(normalizedHost)) {
                    return true;
                }
            }
        }
        List<String> allowlist = properties.getSecurity().getOutbound().getAllowlist();
        if (allowlist != null) {
            for (String entry : allowlist) {
                if (entry == null) {
                    continue;
                }
                String normalizedEntry = entry.trim().toLowerCase(Locale.ROOT);
                if (normalizedEntry.startsWith(PRIVATE_PREFIX)
                        && normalizedEntry.substring(PRIVATE_PREFIX.length()).equals(normalizedHost)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isLocalHostName(String normalizedHost) {
        return "localhost".equals(normalizedHost)
                || normalizedHost.endsWith(".localhost")
                || normalizedHost.endsWith(".local");
    }

    /**
     * Rejects pure-numeric and hex integer hosts such as {@code 2130706433},
     * {@code 0x7f000001} or {@code 0177.0.0.1}, which some resolvers map to loopback/private
     * addresses while bypassing string-based checks.
     */
    private static boolean looksLikeAmbiguousNumericHost(String normalizedHost) {
        if (normalizedHost.matches("^[0-9]+$")) {
            return true;
        }
        if (normalizedHost.matches("^0[xX][0-9a-fA-F]+$")) {
            return true;
        }
        // Dotted forms containing an octal/hex component, e.g. 0177.0.0.1 or 0x7f.0.0.1
        if (normalizedHost.matches("^.*(^|\\.)0[xX][0-9a-fA-F]+.*$")
                || normalizedHost.matches("^.*(^|\\.)0[0-7]{2,}.*$")) {
            return true;
        }
        return false;
    }

    /**
     * 判定地址是否应被阻断。
     *
     * <p><b>M-2 收尾（重要）</b>：旧实现里 {@code privateAllowed} 一旦为 true 就 {@code return false}
     * 全放行，导致 {@code private:169.254.169.254}、{@code private:0.0.0.0}、CGNAT 也能连——
     * 等于「为了放行一个自建内网服务，顺手把云元数据也打开了」。现在改为精确分层：</p>
     * <ul>
     *   <li><b>任何情况下都拒绝</b>（{@code private:} 也不放开）：multicast、any-local（0.0.0.0/8、
     *       ::）、link-local（含 169.254.0.0/16 云元数据）、CGNAT 100.64.0.0/10、198.18.0.0/15、
     *       192.0.0.0/24。</li>
     *   <li><b>仅当 {@code privateAllowed} 时放开</b>：loopback（127/8、::1）、site-local
     *       （10/8、172.16/12、192.168/16）、IPv6 ULA（fc00::/7）。这正是「自建内网/本机
     *       服务」所需要的范围。</li>
     * </ul>
     */
    private boolean isBlockedAddress(InetAddress addr, boolean privateAllowed) {
        if (addr.isMulticastAddress()) {
            return true;
        }
        // ---------------------------------------------------------------
        // 第一层：无论如何都拒绝（private: 也不放开）
        // ---------------------------------------------------------------
        if (addr.isAnyLocalAddress() || addr.isLinkLocalAddress()) {
            // any-local = 0.0.0.0 / ::；link-local = 169.254.0.0/16（云元数据）/ fe80::/10
            return true;
        }
        if (addr instanceof Inet4Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (metadata/link-local),
            // 192.0.0.0/24, 198.18.0.0/15 (benchmark) —— 一律永拒
            if (b0 == 0) return true;
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return true;
            if (b0 == 169 && b1 == 254) return true;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;
            if (b0 == 192 && b1 == 0) return true;
        }

        // ---------------------------------------------------------------
        // 第二层：loopback / site-local / ULA —— 仅 privateAllowed 时放开
        // ---------------------------------------------------------------
        if (addr.isLoopbackAddress() || addr.isSiteLocalAddress()) {
            return !privateAllowed;
        }
        if (addr instanceof Inet6Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            // fc00::/7 Unique Local Address
            if ((b0 & 0xFE) == 0xFC) {
                return !privateAllowed;
            }
        }
        return false;
    }
}
