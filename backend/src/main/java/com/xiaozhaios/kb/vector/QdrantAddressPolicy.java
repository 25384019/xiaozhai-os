package com.xiaozhaios.kb.vector;

import com.xiaozhaios.kb.config.KbVectorProperties;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Qdrant 地址访问策略：<b>只允许本机 / 内网地址</b>，公网地址一律拒绝。
 *
 * <p>与 {@code OutboundUrlValidator}（默认阻断内网）相反：Qdrant 是部署在内网的自建服务，
 * 应当允许 RFC1918 / ULA / loopback，同时坚决拒绝公网地址，防止把知识内容外发到公网。
 */
@Component
public class QdrantAddressPolicy {

    private final KbVectorProperties properties;

    public QdrantAddressPolicy(KbVectorProperties properties) {
        this.properties = properties;
    }

    /**
     * 校验配置的 Qdrant 地址是否合法（仅内网/本机）。
     *
     * @return 校验通过时返回规范化的 {@link URI}
     * @throws IllegalArgumentException 地址非法或指向公网
     */
    public URI validate() {
        String raw = properties.getQdrantUrl();
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("未配置 Qdrant 地址");
        }
        URI uri = URI.create(raw.trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("Qdrant 仅支持 http/https 协议");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Qdrant 地址缺少合法主机名");
        }
        if (!isLocalOrPrivate(host)) {
            throw new IllegalArgumentException("Qdrant 地址只允许本机或内网地址，拒绝公网: " + host);
        }
        return uri;
    }

    /** 判断主机是否属于本机 / 内网。 */
    public static boolean isLocalOrPrivate(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(h)) {
            return true;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            return false;
        }
        for (InetAddress addr : addresses) {
            if (!isPrivateOrLoopback(addr)) {
                return false;
            }
        }
        return addresses.length > 0;
    }

    private static boolean isPrivateOrLoopback(InetAddress addr) {
        // 通配地址（0.0.0.0 / ::）不是明确的「本机」目标，拒绝，避免歧义
        if (addr.isAnyLocalAddress()) {
            return false;
        }
        if (addr.isLoopbackAddress()) {
            return true;
        }
        if (addr instanceof Inet4Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            // 10.0.0.0/8
            if (b0 == 10) return true;
            // 172.16.0.0/12
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;
            // 192.168.0.0/16
            if (b0 == 192 && b1 == 168) return true;
            // 127.0.0.0/8
            if (b0 == 127) return true;
            // 169.254.0.0/16 (link-local)
            if (b0 == 169 && b1 == 254) return true;
            return false;
        } else if (addr instanceof Inet6Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            // fc00::/7 ULA
            if ((b0 & 0xFE) == 0xFC) return true;
            return addr.isLoopbackAddress();
        }
        return false;
    }
}
