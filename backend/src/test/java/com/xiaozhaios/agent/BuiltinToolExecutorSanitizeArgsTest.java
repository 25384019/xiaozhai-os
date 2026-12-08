package com.xiaozhaios.agent;

import com.xiaozhaios.agent.tool.BuiltinToolExecutor;
import com.xiaozhaios.kernel.audit.AuditSanitizer;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 4 项回归：{@code BuiltinToolExecutor.sanitizeArgs} 必须走 {@link AuditSanitizer}，
 * 不能再把密钥原样写进工具回执（{@code sanitized_args_json}）。
 */
class BuiltinToolExecutorSanitizeArgsTest {

    @Test
    void sensitiveKeysAreRedactedInToolReceipt() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("title", "周报");
        args.put("apiKey", "sk-live-abcdefgh12345678");
        args.put("password", "hunter2");

        Map<String, Object> sanitized = BuiltinToolExecutor.sanitizeArgs(args);

        assertEquals(AuditSanitizer.MASK, sanitized.get("apiKey"), "工具回执中的 apiKey 必须掩码");
        assertEquals(AuditSanitizer.MASK, sanitized.get("password"), "工具回执中的 password 必须掩码");
        assertEquals("周报", sanitized.get("title"), "非敏感字段保留");
    }

    @Test
    void longBodyIsStillTruncatedForReceipt() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("contentMarkdown", "x".repeat(1000));

        String value = (String) BuiltinToolExecutor.sanitizeArgs(args).get("contentMarkdown");
        assertTrue(value.endsWith("...<truncated>"), "回执正文仍需长度收敛");
        assertTrue(value.length() < 1000);
    }

    @Test
    void nullArgsYieldsEmptyMap() {
        assertTrue(BuiltinToolExecutor.sanitizeArgs(null).isEmpty());
    }

    @Test
    void doesNotLeakSecretValueUnderHarmlessKey() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("note", "Bearer abcdefghijklmnop");

        Object value = BuiltinToolExecutor.sanitizeArgs(args).get("note");
        assertEquals(AuditSanitizer.MASK, value, "Bearer 形态的值即便键名无害也必须掩码");
        assertFalse(String.valueOf(value).contains("abcdefghijklmnop"));
    }
}
