package com.xiaozhaios.kernel.crypto;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 主密钥环（S-1 + H-1 修复的核心）。
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li><b>多版本</b>：按版本号保存多个主密钥，版本来源优先级为
 *       {@code APP_MASTER_KEY_V<n>} → {@code xiaozhai.security.keys.v<n>}。
 *       当前写入版本由 {@code APP_MASTER_KEY_VERSION}（属性 {@code xiaozhai.security.key-version}）指定。</li>
 *   <li><b>向后兼容</b>：一个版本都没配置时，退化为单密钥模式，
 *       即把 {@code APP_MASTER_KEY}/{@code xiaozhai.security.master-key} 当作当前版本的唯一密钥，
 *       与历史行为完全一致。</li>
 *   <li><b>默认值可识别</b>：内置开发默认密钥 {@link #DEV_DEFAULT_KEY} 会被标记为「未配置」，
 *       供 {@code /sys/config} 如实上报 {@code masterKeyConfigured=false}，并在非生产环境打 WARN。</li>
 *   <li><b>生产 fail-fast</b>：{@code prod}/{@code production} profile 下，若<b>当前写入版本</b>仍使用内置默认值、
 *       或长度不足 {@link #MIN_KEY_BYTES}，直接抛异常让 Spring 启动失败，绝不静默用弱密钥加密。
 *       历史版本仅用于解密旧密文，弱/默认值只告警不阻塞启动，保证轮换迁移本身可以启动。</li>
 * </ul>
 *
 * <p>密钥派生方式保持不变（SHA-256(raw) → AES-256），因此历史密文只要对应版本的原始字符串不变即可解密。</p>
 */
@Component
public class MasterKeyRing {

    private static final Logger log = LoggerFactory.getLogger(MasterKeyRing.class);

    /** 内置开发默认主密钥；出现在任何生效密钥上都会被判定为「未显式配置」。 */
    public static final String DEV_DEFAULT_KEY = "dev-only-32-byte-master-key-0001";

    /** 生产环境要求的最小密钥字节数。 */
    public static final int MIN_KEY_BYTES = 32;

    /** 支持扫描的最大版本号（APP_MASTER_KEY_V1..V64）。 */
    private static final int MAX_SUPPORTED_VERSION = 64;

    private static final String VERSIONED_ENV_PREFIX = "APP_MASTER_KEY_V";
    private static final String VERSIONED_PROPERTY_PREFIX = "xiaozhai.security.keys.v";

    private final Map<Integer, SecretKey> keys;
    private final Map<Integer, Integer> keyLengthBytes;
    private final int currentVersion;
    private final boolean configured;
    private final boolean usingDefaultKey;

    /**
     * Spring 注入用构造器：从 {@link Environment} 读取版本化密钥，从配置属性读取单密钥与当前版本。
     */
    @Autowired
    public MasterKeyRing(XiaoZhaiProperties properties, Environment environment) {
        this(readVersionedKeys(environment),
                properties.getSecurity().getKeyVersion(),
                properties.getSecurity().getMasterKey(),
                environment.acceptsProfiles(Profiles.of("prod", "production")));
    }

    /**
     * 可测试构造器。
     *
     * @param versionedKeys     版本 → 原始密钥字符串（可为空，空则退化为单密钥）
     * @param currentVersion    当前写入版本（&lt;=0 视为 1）
     * @param fallbackKey       单密钥模式下的主密钥（{@code APP_MASTER_KEY}）
     * @param productionProfile 是否生产 profile（决定 fail-fast）
     */
    public MasterKeyRing(Map<Integer, String> versionedKeys, int currentVersion,
                         String fallbackKey, boolean productionProfile) {
        int resolvedCurrent = currentVersion > 0 ? currentVersion : 1;

        Map<Integer, String> resolved = new TreeMap<>();
        if (versionedKeys != null) {
            versionedKeys.forEach((version, raw) -> {
                if (version != null && version > 0 && raw != null && !raw.isBlank()) {
                    resolved.put(version, raw);
                }
            });
        }

        if (resolved.isEmpty()) {
            // 未配置多版本：完全等价于旧的单密钥行为
            resolved.put(resolvedCurrent, fallbackKey);
        } else if (!resolved.containsKey(resolvedCurrent)
                && fallbackKey != null && !fallbackKey.isBlank()
                && !DEV_DEFAULT_KEY.equals(fallbackKey)) {
            // 配了历史版本、但当前版本只给了 APP_MASTER_KEY 的过渡场景
            resolved.put(resolvedCurrent, fallbackKey);
        }

        if (!resolved.containsKey(resolvedCurrent)) {
            throw new IllegalStateException("主密钥环配置错误：APP_MASTER_KEY_VERSION=" + resolvedCurrent
                    + " 不在已配置的密钥版本 " + resolved.keySet()
                    + " 中，且未提供可用的 APP_MASTER_KEY；请补充 APP_MASTER_KEY_V"
                    + resolvedCurrent + " 或修正版本号");
        }

        Map<Integer, SecretKey> derived = new LinkedHashMap<>();
        Map<Integer, Integer> lengths = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : resolved.entrySet()) {
            String raw = entry.getValue();
            if (raw == null || raw.isBlank()) {
                throw new IllegalStateException("主密钥环配置错误：版本 v" + entry.getKey() + " 的密钥为空");
            }
            int byteLength = raw.getBytes(StandardCharsets.UTF_8).length;
            lengths.put(entry.getKey(), byteLength);
            boolean currentVersionKey = entry.getKey() == resolvedCurrent;
            if (byteLength < MIN_KEY_BYTES) {
                String message = "主密钥版本 v" + entry.getKey() + " 长度不足：UTF-8 " + byteLength
                        + " 字节 < " + MIN_KEY_BYTES + " 字节";
                if (productionProfile && currentVersionKey) {
                    throw new IllegalStateException("生产环境禁止使用弱主密钥（fail-fast）：" + message
                            + "；请通过 APP_MASTER_KEY_V<n> 注入至少 " + MIN_KEY_BYTES + " 字节的强随机密钥");
                }
                // 历史版本只用于解密旧数据，不阻塞启动（否则轮换迁移无法启动），但必须告警
                log.warn("[安全警告] {}；该版本仅用于解密历史密文"
                        + (productionProfile ? "，请尽快用 /api/v1/sys/crypto/migrate 重加密后下线" : ""), message);
            }
            derived.put(entry.getKey(), deriveAes256Key(raw));
        }

        this.keys = Collections.unmodifiableMap(derived);
        this.keyLengthBytes = Collections.unmodifiableMap(lengths);
        this.currentVersion = resolvedCurrent;

        String currentRaw = resolved.get(resolvedCurrent);
        this.usingDefaultKey = resolved.values().stream().anyMatch(DEV_DEFAULT_KEY::equals);
        this.configured = !DEV_DEFAULT_KEY.equals(currentRaw);

        if (productionProfile && !configured) {
            throw new IllegalStateException("生产环境禁止使用内置默认主密钥（fail-fast）：检测到当前版本 v"
                    + resolvedCurrent + " 仍为开发默认值；请通过 APP_MASTER_KEY（或 APP_MASTER_KEY_V"
                    + resolvedCurrent + "）注入至少 " + MIN_KEY_BYTES + " 字节的强随机密钥");
        }
        if (!configured) {
            log.warn("[安全警告] 当前使用内置开发默认主密钥（版本 v{}）：仅限本地开发/演示。"
                    + "生产环境必须注入 APP_MASTER_KEY/APP_MASTER_KEY_V<n>，否则启动将失败。", resolvedCurrent);
        } else if (usingDefaultKey) {
            log.warn("[安全警告] 密钥环历史版本仍包含内置开发默认主密钥：可能存在用它加密的旧数据，"
                    + "请通过 /api/v1/sys/crypto/migrate 重加密后尽快下线该版本");
        }
        if (keys.size() > 1) {
            log.info("主密钥环已加载 {} 个版本 {}；当前写入版本 v{}，历史密文按 key_version 选键解密",
                    keys.size(), new TreeSet<>(keys.keySet()), currentVersion);
        }
    }

    /**
     * 按版本取密钥；版本号为空或非正数时回退到当前版本（兼容历史记录 key_version 缺省）。
     *
     * @throws IllegalStateException 版本不在密钥环中时明确报错，绝不静默改用当前密钥
     */
    public SecretKey keyFor(Integer version) {
        int resolved = (version == null || version <= 0) ? currentVersion : version;
        SecretKey key = keys.get(resolved);
        if (key == null) {
            throw new IllegalStateException("主密钥环中不存在版本 v" + resolved
                    + "（已配置版本：" + new TreeSet<>(keys.keySet()) + "）；"
                    + "请确认 APP_MASTER_KEY_V" + resolved + " 已配置且 APP_MASTER_KEY_VERSION 正确");
        }
        return key;
    }

    public SecretKey currentKey() {
        return keyFor(currentVersion);
    }

    public int currentVersion() {
        return currentVersion;
    }

    public boolean hasVersion(Integer version) {
        return version != null && keys.containsKey(version);
    }

    public Set<Integer> availableVersions() {
        return Collections.unmodifiableSet(new TreeSet<>(keys.keySet()));
    }

    /** 当前版本是否由外部显式配置（非内置默认值）。 */
    public boolean isConfigured() {
        return configured;
    }

    /** 生效密钥中是否含有内置开发默认值（含历史版本）。 */
    public boolean isUsingDefaultKey() {
        return usingDefaultKey;
    }

    /** 当前版本密钥的 UTF-8 字节长度；仅用于健康/配置上报，不泄露内容。 */
    public Optional<Integer> currentKeyLengthBytes() {
        return Optional.ofNullable(keyLengthBytes.get(currentVersion));
    }

    private static Map<Integer, String> readVersionedKeys(Environment environment) {
        Map<Integer, String> collected = new TreeMap<>();
        for (int version = 1; version <= MAX_SUPPORTED_VERSION; version++) {
            String raw = environment.getProperty(VERSIONED_ENV_PREFIX + version);
            if (raw == null || raw.isBlank()) {
                raw = environment.getProperty(VERSIONED_PROPERTY_PREFIX + version);
            }
            if (raw != null && !raw.isBlank()) {
                collected.put(version, raw);
            }
        }
        return collected;
    }

    /** SHA-256(raw) → AES-256 密钥；保持与历史实现一致，避免既有密文失效。 */
    private static SecretKey deriveAes256Key(String rawKey) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = sha256.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Failed to derive AES-256 master key", e);
        }
    }
}
