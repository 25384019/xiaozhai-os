package com.xiaozhaios.kernel.audit;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审计脱敏「截断语义」回归测试（第 4 项）。
 *
 * <p>证明三个被纠正的错误语义：</p>
 * <ol>
 *   <li>集合超 50 项用 {@link AuditSanitizer#TRUNCATED_ITEMS} 标记，而不是误用
 *       {@link AuditSanitizer#MASK}（{@code MASK} 的语义是「敏感值已脱敏」）；</li>
 *   <li>预算/深度耗尽用 {@link AuditSanitizer#TRUNCATED}，不污染非敏感字段；</li>
 *   <li>顶层有大量键时，顶层键也消耗预算（旧实现顶层 forEach 不消耗预算）。</li>
 * </ol>
 */
class AuditSanitizerTruncationTest {

    @Test
    void listOver50UsesTruncatedItemsNotMask() {
        List<Object> big = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            big.add("item-" + i);
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("items", big);

        @SuppressWarnings("unchecked")
        List<Object> sanitized = (List<Object>) AuditSanitizer.sanitize(meta).get("items");

        // 前 50 个保留 + 1 个截断标记
        assertEquals(AuditSanitizer.MAX_LIST_ITEMS + 1, sanitized.size());
        assertEquals(AuditSanitizer.TRUNCATED_ITEMS, sanitized.get(sanitized.size() - 1),
                "超 50 项应以 TRUNCATED_ITEMS 标记，而非 MASK");
        assertTrue(sanitized.stream().noneMatch(AuditSanitizer.MASK::equals),
                "被截断的普通条目不应被误标为敏感掩码 MASK");
    }

    @Test
    void budgetExhaustionUsesTruncatedNotMaskOnNonSensitiveFields() {
        // 构建一个远超预算（2000 节点）的深层/宽结构，强制耗尽预算
        Map<String, Object> root = new LinkedHashMap<>();
        for (int i = 0; i < 2500; i++) {
            root.put("field_" + i, "v" + i);
        }
        Map<String, Object> sanitized = AuditSanitizer.sanitize(root);
        // 预算耗尽后应出现 TRUNCATED（非敏感字段被标「因资源上限未处理」而不是 MASK）
        boolean hasTruncated = sanitized.values().stream()
                .anyMatch(v -> AuditSanitizer.TRUNCATED.equals(v));
        assertTrue(hasTruncated, "预算耗尽应产生 TRUNCATED 标记");
        boolean anyMask = sanitized.values().stream().anyMatch(AuditSanitizer.MASK::equals);
        assertTrue(!anyMask, "非敏感字段不得因预算耗尽被误标为 MASK，实际=" +
                sanitized.values().stream().filter(AuditSanitizer.MASK::equals).findFirst().orElse("none"));
    }

    @Test
    void arrayOver50UsesTruncatedItems() {
        Object bigArray = new String[80];
        for (int i = 0; i < 80; i++) {
            ((String[]) bigArray)[i] = "e" + i;
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("arr", bigArray);

        @SuppressWarnings("unchecked")
        List<Object> sanitized = (List<Object>) AuditSanitizer.sanitize(meta).get("arr");
        assertEquals(AuditSanitizer.MAX_LIST_ITEMS + 1, sanitized.size());
        assertEquals(AuditSanitizer.TRUNCATED_ITEMS, sanitized.get(sanitized.size() - 1));
    }
}
