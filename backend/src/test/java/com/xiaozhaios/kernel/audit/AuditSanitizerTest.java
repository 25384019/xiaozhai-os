package com.xiaozhaios.kernel.audit;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M-8 回归测试：审计脱敏必须有敏感键名黑名单（含嵌套 Map/List、大小写混合键名），
 * 同时保留长度截断与非敏感字段的可追溯性。
 */
class AuditSanitizerTest {

    // ---------------------------------------------------------------- 键名黑名单

    @Test
    void sensitiveKeysAreMaskedRegardlessOfCaseAndStyle() {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("password", "hunter2");
        meta.put("passwd", "hunter2");
        meta.put("secret", "s3cr3t-value");
        meta.put("token", "tok_abc123");
        meta.put("apiKey", "sk-live-real-key");
        meta.put("api_key", "sk-live-real-key");
        meta.put("authorization", "Bearer abcdefghijklmn");
        meta.put("cookie", "session=xyz");
        meta.put("privateKey", "-----BEGIN RSA PRIVATE KEY-----");
        meta.put("masterKey", "dev-only-key");
        meta.put("credential", "user:pass");

        Map<String, Object> sanitized = AuditSanitizer.sanitize(meta);

        for (String key : meta.keySet()) {
            assertEquals(AuditSanitizer.MASK, sanitized.get(key),
                    "敏感键必须整体掩码: " + key);
        }
    }

    @Test
    void mixedCaseAndKebabAndSnakeKeysAreCovered() {
        assertTrue(AuditSanitizer.isSensitiveKey("API_KEY"));
        assertTrue(AuditSanitizer.isSensitiveKey("ApiKey"));
        assertTrue(AuditSanitizer.isSensitiveKey("api-key"));
        assertTrue(AuditSanitizer.isSensitiveKey("api_key"));
        assertTrue(AuditSanitizer.isSensitiveKey("apikey"));
        assertTrue(AuditSanitizer.isSensitiveKey("x-api-key"));
        assertTrue(AuditSanitizer.isSensitiveKey("userPassword"));
        assertTrue(AuditSanitizer.isSensitiveKey("USER_PASSWORD"));
        assertTrue(AuditSanitizer.isSensitiveKey("clientSecret"));
        assertTrue(AuditSanitizer.isSensitiveKey("client_secret"));
        assertTrue(AuditSanitizer.isSensitiveKey("accessToken"));
        assertTrue(AuditSanitizer.isSensitiveKey("refresh_token"));
        assertTrue(AuditSanitizer.isSensitiveKey("masterKey"));
        assertTrue(AuditSanitizer.isSensitiveKey("Master-Key"));
        assertTrue(AuditSanitizer.isSensitiveKey("privateKey"));
        assertTrue(AuditSanitizer.isSensitiveKey("db.credentials"));
    }

    @Test
    void harmlessKeysAreNotMasked() {
        assertFalse(AuditSanitizer.isSensitiveKey("toolKey"));
        assertFalse(AuditSanitizer.isSensitiveKey("title"));
        assertFalse(AuditSanitizer.isSensitiveKey("ownerId"));
        assertFalse(AuditSanitizer.isSensitiveKey(null));
        assertFalse(AuditSanitizer.isSensitiveKey(""));
        // 引用与计数不是凭据本身，掩掉会丢可追溯性
        assertFalse(AuditSanitizer.isSensitiveKey("secretRefId"),
                "secretRefId 是对密钥的引用，不是密钥本身");
        assertFalse(AuditSanitizer.isSensitiveKey("promptTokens"));
        assertFalse(AuditSanitizer.isSensitiveKey("maskedKey"));
    }

    // ---------------------------------------------------------------- 嵌套结构

    @Test
    void nestedMapIsRecursivelySanitized() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("apiKey", "sk-nested-secret");
        inner.put("region", "cn-north");

        Map<String, Object> outer = new LinkedHashMap<>();
        outer.put("provider", inner);
        outer.put("action", "create");

        Map<String, Object> sanitized = AuditSanitizer.sanitize(outer);

        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) sanitized.get("provider");
        assertEquals(AuditSanitizer.MASK, nested.get("apiKey"), "嵌套 Map 里的密钥必须掩码");
        assertEquals("cn-north", nested.get("region"), "非敏感嵌套字段保留");
        assertEquals("create", sanitized.get("action"));
    }

    @Test
    void listOfMapsIsSanitized() {
        Map<String, Object> entry1 = new LinkedHashMap<>();
        entry1.put("password", "p1");
        entry1.put("user", "alice");
        Map<String, Object> entry2 = new LinkedHashMap<>();
        entry2.put("PASSWORD", "p2");
        entry2.put("user", "bob");

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("accounts", List.of(entry1, entry2));

        Map<String, Object> sanitized = AuditSanitizer.sanitize(meta);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> accounts = (List<Map<String, Object>>) sanitized.get("accounts");

        assertEquals(2, accounts.size());
        assertEquals(AuditSanitizer.MASK, accounts.get(0).get("password"));
        assertEquals("alice", accounts.get(0).get("user"));
        assertEquals(AuditSanitizer.MASK, accounts.get(1).get("PASSWORD"),
                "大小写混合的嵌套键也必须掩码");
        assertEquals("bob", accounts.get(1).get("user"));
    }

    @Test
    void deeplyNestedMapInsideListInsideMapIsCovered() {
        Map<String, Object> level3 = new LinkedHashMap<>();
        level3.put("token", "tok_deep");
        Map<String, Object> level2 = new LinkedHashMap<>();
        level2.put("creds", List.of(level3));
        Map<String, Object> level1 = new LinkedHashMap<>();
        level1.put("payload", level2);

        Map<String, Object> sanitized = AuditSanitizer.sanitize(level1);

        String flat = String.valueOf(sanitized);
        assertFalse(flat.contains("tok_deep"), "深层嵌套里的 token 不得泄露，实际=" + flat);
        assertTrue(flat.contains(AuditSanitizer.MASK));
    }

    // ---------------------------------------------------------------- 长度截断（保留）

    @Test
    void longNonSensitiveStringsAreStillTruncated() {
        String longText = "x".repeat(500);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("excerpt", longText);

        String value = (String) AuditSanitizer.sanitize(meta).get("excerpt");
        assertEquals(AuditSanitizer.MAX_TEXT_CHARS, value.length(), "非敏感长文本仍截断到 200");
    }

    @Test
    void scalarTypesArePreserved() {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("count", 42);
        meta.put("ok", true);
        meta.put("ratio", 0.5);

        Map<String, Object> sanitized = AuditSanitizer.sanitize(meta);
        assertEquals(42, sanitized.get("count"));
        assertEquals(true, sanitized.get("ok"));
        assertEquals(0.5, sanitized.get("ratio"));
    }

    @Test
    void nullMetaYieldsEmptyMap() {
        assertTrue(AuditSanitizer.sanitize(null).isEmpty());
    }

    // ---------------------------------------------------------------- 值形态识别

    @Test
    void secretLookingValuesAreMaskedEvenUnderHarmlessKeys() {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("note", "sk-live-abcdefgh12345678");
        meta.put("header", "Bearer abcdefghijklmnop");
        meta.put("raw", "-----BEGIN RSA PRIVATE KEY-----MIIE...");

        Map<String, Object> sanitized = AuditSanitizer.sanitize(meta);

        assertEquals(AuditSanitizer.MASK, sanitized.get("note"), "sk- 形态必须掩码");
        assertEquals(AuditSanitizer.MASK, sanitized.get("header"), "Bearer 形态必须掩码");
        assertEquals(AuditSanitizer.MASK, sanitized.get("raw"), "私钥块必须掩码");
    }

    @Test
    void jwtLikeValueIsMasked() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1c3JfMSJ9.c2lnbmF0dXJlLXZhbHVl";
        assertTrue(AuditSanitizer.looksLikeSecretValue(jwt));
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("blob", jwt);
        assertEquals(AuditSanitizer.MASK, AuditSanitizer.sanitize(meta).get("blob"));
    }

    @Test
    void ordinaryTextIsNotFalselyMasked() {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("title", "2026 年第 49 周周报");
        meta.put("status", "SUCCEEDED");
        Map<String, Object> sanitized = AuditSanitizer.sanitize(meta);
        assertEquals("2026 年第 49 周周报", sanitized.get("title"));
        assertEquals("SUCCEEDED", sanitized.get("status"));
    }
}
