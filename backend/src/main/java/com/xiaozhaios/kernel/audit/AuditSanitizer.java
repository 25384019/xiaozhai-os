package com.xiaozhaios.kernel.audit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 审计日志脱敏器（SECURITY-REVIEW M-8）。
 *
 * <p><b>缺陷</b>：原 {@code AuditService.sanitize} 只把字符串截到 200 字符，
 * 完全不识别 {@code apiKey / password / token / secret} 这类敏感键名。一旦新增工具
 * 或字段把凭据放进审计 meta，就会原样落 {@code sys_audit_event.sanitized_meta_json}。</p>
 *
 * <p><b>本类做什么</b>：</p>
 * <ol>
 *   <li><b>敏感键名黑名单</b>：命中即整体替换为 {@link #MASK}，不管值是什么类型、
 *       也不管值有多长。键名比较会先归一化（小写 + 去掉 {@code _ - . 空格}），
 *       因此 {@code apiKey / api_key / API-KEY / apikey / x-api-key} 全部命中；
 *       同时支持包含式匹配（{@code userPassword}、{@code client_secret} 亦命中）。</li>
 *   <li><b>值模式识别</b>：即使键名无害（如 {@code note}），值里出现典型凭据形态
 *       （{@code sk-****}、{@code Bearer ****}、JWT、私钥块）也会被整体掩码。</li>
 *   <li><b>递归处理嵌套结构</b>：Map / List / 数组逐层脱敏，而不是只处理顶层标量。</li>
 *   <li><b>保留长度截断</b>：非敏感字符串仍截到 {@link #MAX_TEXT_CHARS} 字符，
 *       防止单条审计把整篇正文写进去。</li>
 * </ol>
 *
 * <p>本类为纯函数、无状态，便于单测与复用。</p>
 */
public final class AuditSanitizer {

    /** 命中敏感键名或敏感值形态时写入的掩码。 */
    public static final String MASK = "***REDACTED***";

    /** 非敏感字符串值的最大保留长度（原有行为，保持不变）。 */
    public static final int MAX_TEXT_CHARS = 200;

    /**
     * 集合/数组被「条数上限」截断时追加的标记。
     *
     * <p>旧实现错误地复用 {@link #MASK} 来代表「这里有东西被截掉了」，但 {@code MASK}
     * 的语义是「敏感值已脱敏」，两者混淆会让审计读者误以为被截断的条目是密钥。
     * 现改为语义明确的 {@link #TRUNCATED_ITEMS}。</p>
     */
    public static final String TRUNCATED_ITEMS = "[TRUNCATED_ITEMS]";

    /**
     * 预算 / 深度耗尽时写入的标记。
     *
     * <p>旧实现在预算耗尽时对所有字段（包括完全非敏感的 title/status）返回 {@code MASK}，
     * 把「因资源上限没来得及处理」错标成「敏感值已脱敏」，污染了非敏感字段。现改为
     * 语义明确的 {@link #TRUNCATED}。</p>
     */
    public static final String TRUNCATED = "[TRUNCATED]";

    /** 单个集合/数组最多保留的元素数（超过则截断并标记）。 */
    public static final int MAX_LIST_ITEMS = 50;

    /** 单次脱敏最多展开的节点数，防止超深/超宽结构打爆堆（DoS 防护）。 */
    private static final int MAX_NODES = 2000;

    /** 最大递归深度，防御恶意自引用或极深结构。 */
    private static final int MAX_DEPTH = 8;

    /**
     * 敏感「键名」黑名单（归一化后比较，归一化 = 小写并去掉 _ - . 空格）。
     */
    private static final Set<String> SENSITIVE_KEY_EXACT = Set.of(
            "password", "passwd", "pwd", "passphrase",
            "secret", "clientsecret", "appsecret",
            "token", "accesstoken", "refreshtoken", "idtoken", "bearertoken", "authtoken",
            "apikey", "apisecret", "accesskey", "secretkey", "privatekey", "publickey",
            "masterkey", "keyring", "encryptionkey", "signingkey", "sessionkey",
            "authorization", "bearer",
            "cookie", "setcookie", "sessioncookie",
            "credential", "credentials",
            "dsn", "connectionstring",
            // 本项目内部字段
            "iv", "ciphertext", "ciphertextb64", "nonce", "salt", "hmac"
    );

    /**
     * 包含式匹配的敏感键名片段。用于覆盖 userPassword / client_secret / db-password
     * 这类带前缀/后缀的键名（精确集合无法穷举）。
     */
    private static final String[] SENSITIVE_KEY_FRAGMENTS = {
            "password", "passwd", "secret", "token", "apikey", "privatekey",
            "masterkey", "credential", "authorization", "cookie", "accesskey",
            "signingkey", "encryptionkey", "ciphertext"
    };

    /**
     * 与上面片段「长得像但不是凭据」的键名白名单。
     *
     * <p>为什么要这一步：{@code secretRefId} 是对密钥保险箱的<b>引用</b>（不是密钥本身），
     * {@code promptTokens/completionTokens} 是<b>计数</b>，{@code maskedKey} 已经是掩码。
     * 把它们也打码会让审计失去可追溯性——而可追溯正是审计存在的意义。</p>
     */
    private static final Set<String> NON_SENSITIVE_EXCEPTIONS = Set.of(
            "secretref", "secretrefid", "secretrefname",
            "maskedkey", "maskedsecret",
            "tokencount", "prompttokens", "completiontokens", "totaltokens",
            "tokentype", "tokenusage", "tokenbudget", "maxtokens",
            "keyversion", "keyid", "tokenid",
            "cookiecount", "cookiename"
    );

    /**
     * 值形态特征：即便键名无害，值本身像凭据也要掩码。
     * 用简单前缀/正则判断，避免引入额外依赖。
     */
    private static final java.util.regex.Pattern JWT_PATTERN =
            java.util.regex.Pattern.compile("^eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}$");
    private static final java.util.regex.Pattern BEARER_PATTERN =
            java.util.regex.Pattern.compile("(?i)^\\s*bearer\\s+[A-Za-z0-9._~+/=-]{8,}\\s*$");
    private static final java.util.regex.Pattern SK_PATTERN =
            java.util.regex.Pattern.compile("^sk-[A-Za-z0-9_-]{8,}$");
    private static final String PRIVATE_KEY_BLOCK_MARKER = "-----BEGIN ";

    private AuditSanitizer() {
    }

    /**
     * 脱敏入口：递归处理 Map/List/数组/标量。
     *
     * @param meta 原始审计 meta（可为 null）
     * @return 已脱敏的新 map（始终非 null，保持插入顺序）
     */
    public static Map<String, Object> sanitize(Map<String, Object> meta) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (meta == null || meta.isEmpty()) {
            return result;
        }
        int[] budget = {MAX_NODES};
        meta.forEach((key, value) -> {
            if (value == null) {
                return;
            }
            // 缺陷修复（第 4 项）：顶层 forEach 之前不消耗预算，导致「顶层有 N 个键」时
            // 实际只按值递归消耗，顶层键本身不入账。这里为每个顶层键扣一次预算。
            if (budget[0] <= 0) {
                result.put(key, TRUNCATED);
                return;
            }
            budget[0]--;
            if (isSensitiveKey(key)) {
                // 命中敏感键名：整体替换为掩码，不保留哪怕截断后的原文
                result.put(key, MASK);
                return;
            }
            result.put(key, sanitizeValue(value, 0, budget));
        });
        return result;
    }

    /**
     * 递归脱敏单个值（供上面的 sanitize 与外部复用）。
     */
    @SuppressWarnings("unchecked")
    public static Object sanitizeValue(Object value, int depth, int[] budget) {
        if (value == null) {
            return null;
        }
        if (budget[0] <= 0 || depth > MAX_DEPTH) {
            // 缺陷修复（第 4 项）：预算/深度耗尽不再返回 MASK（会被误解为「敏感值」），
            // 改为 TRUNCATED，避免污染非敏感字段。
            return TRUNCATED;
        }
        budget[0]--;

        if (value instanceof String text) {
            return sanitizeString(text);
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> nested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String nestedKey = String.valueOf(entry.getKey());
                Object nestedValue = entry.getValue();
                if (nestedValue == null) {
                    continue;
                }
                if (isSensitiveKey(nestedKey)) {
                    // 嵌套结构里的敏感键同样整体掩码（覆盖 Map 嵌套场景）
                    nested.put(nestedKey, MASK);
                } else {
                    nested.put(nestedKey, sanitizeValue(nestedValue, depth + 1, budget));
                }
            }
            return nested;
        }
        if (value instanceof List<?> list) {
            List<Object> sanitizedList = new ArrayList<>(Math.min(list.size(), MAX_LIST_ITEMS));
            boolean truncated = false;
            for (Object item : list) {
                if (sanitizedList.size() >= MAX_LIST_ITEMS) {
                    truncated = true;
                    break;
                }
                sanitizedList.add(sanitizeValue(item, depth + 1, budget));
            }
            if (truncated) {
                // 缺陷修复（第 4 项）：超 50 项用 TRUNCATED_ITEMS 标记，而不是误用 MASK
                sanitizedList.add(TRUNCATED_ITEMS);
            }
            return sanitizedList;
        }
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            List<Object> sanitizedArray = new ArrayList<>(Math.min(length, MAX_LIST_ITEMS));
            for (int i = 0; i < length && i < MAX_LIST_ITEMS; i++) {
                sanitizedArray.add(sanitizeValue(java.lang.reflect.Array.get(value, i), depth + 1, budget));
            }
            if (length > MAX_LIST_ITEMS) {
                sanitizedArray.add(TRUNCATED_ITEMS);
            }
            return sanitizedArray;
        }
        // 其它对象转为字符串再脱敏，避免把对象 toString 里的凭据漏出去
        return sanitizeString(String.valueOf(value));
    }

    /**
     * 对单个字符串做「值形态」判断 + 长度截断。
     */
    public static String sanitizeString(String text) {
        if (text == null) {
            return null;
        }
        if (looksLikeSecretValue(text)) {
            return MASK;
        }
        return text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) : text;
    }

    /**
     * 判断键名是否属于敏感键名黑名单。
     *
     * <p>归一化规则：小写 + 去掉 {@code _ - . 空格}，因此 camelCase / snake_case /
     * kebab-case / 大小写混合都能覆盖。</p>
     */
    public static boolean isSensitiveKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = normalizeKey(key);
        if (NON_SENSITIVE_EXCEPTIONS.contains(normalized)) {
            return false;
        }
        if (SENSITIVE_KEY_EXACT.contains(normalized)) {
            return true;
        }
        for (String fragment : SENSITIVE_KEY_FRAGMENTS) {
            if (normalized.contains(fragment)) {
                // secretRefId / tokenCount 这类「引用/计数」已在上面放行
                return true;
            }
        }
        return false;
    }

    /**
     * 判断字符串值本身是否像凭据。
     */
    public static boolean looksLikeSecretValue(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.startsWith(PRIVATE_KEY_BLOCK_MARKER)) {
            return true;
        }
        if (JWT_PATTERN.matcher(trimmed).matches()) {
            return true;
        }
        if (BEARER_PATTERN.matcher(trimmed).matches()) {
            return true;
        }
        if (SK_PATTERN.matcher(trimmed).matches()) {
            return true;
        }
        // Authorization 头原样出现（值里带 "Basic xxx" 也算）
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return lower.startsWith("bearer ") || lower.startsWith("basic ");
    }

    /** 键名归一化：小写并去掉分隔符，保证 camel/snake/kebab/大小写混合都能命中。 */
    static String normalizeKey(String key) {
        StringBuilder sb = new StringBuilder(key.length());
        for (char c : key.toCharArray()) {
            if (c == '_' || c == '-' || c == '.' || c == ' ' || c == '\t') {
                continue;
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /**
     * 供调用方按需构建「敏感键集合」快照（只读，便于文档与测试对照）。
     */
    public static Set<String> sensitiveKeySnapshot() {
        Set<String> snapshot = new LinkedHashSet<>(SENSITIVE_KEY_EXACT);
        for (String fragment : SENSITIVE_KEY_FRAGMENTS) {
            snapshot.add("*" + fragment + "*");
        }
        return snapshot;
    }
}
