package com.xiaozhaios.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.support.ApprovalFingerprint;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 纯单元测试（不启动 Spring、不连数据库）：
 * 覆盖「审批参数规范指纹」与「工具风险策略」，这两条是 Agent 审批写笔记全链路的安全地基。
 */
class AgentApprovalFingerprintTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static Map<String, Object> createNoteArgs(String title) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("kbId", "kbb_alice_default");
        args.put("title", title);
        args.put("contentMarkdown", "# 自动笔记\n\n正文");
        return args;
    }

    @Test
    @DisplayName("同一份参数（键顺序不同）得到完全相同的指纹")
    void fingerprintIsDeterministicRegardlessOfKeyOrder() {
        Map<String, Object> ordered = createNoteArgs("Mock Agent 自动生成笔记");
        Map<String, Object> reversed = new LinkedHashMap<>();
        reversed.put("contentMarkdown", ordered.get("contentMarkdown"));
        reversed.put("title", ordered.get("title"));
        reversed.put("kbId", ordered.get("kbId"));

        String hash1 = ApprovalFingerprint.compute(objectMapper, "kb.create_note", "kbb_alice_default", null, ordered);
        String hash2 = ApprovalFingerprint.compute(objectMapper, "kb.create_note", "kbb_alice_default", null, reversed);

        assertEquals(hash1, hash2);
        assertEquals(64, hash1.length(), "SHA-256 十六进制字符串必须是 64 位");
    }

    @Test
    @DisplayName("参数被篡改（正文/目标/动作类型）必然得到不同指纹，从而触发 APPROVAL_MISMATCH")
    void fingerprintChangesWhenAnythingIsTampered() {
        Map<String, Object> original = createNoteArgs("会议纪要");
        String baseline = ApprovalFingerprint.compute(objectMapper, "kb.create_note", "kbb_alice_default", null, original);

        String tamperedContent = ApprovalFingerprint.compute(objectMapper, "kb.create_note",
                "kbb_alice_default", null, createNoteArgs("会议纪要（被偷偷改写）"));
        String tamperedTarget = ApprovalFingerprint.compute(objectMapper, "kb.create_note",
                "kbb_bob_default", null, original);
        String tamperedAction = ApprovalFingerprint.compute(objectMapper, "kb.delete_document",
                "kbb_alice_default", null, original);
        String tamperedVersion = ApprovalFingerprint.compute(objectMapper, "kb.create_note",
                "kbb_alice_default", 2L, original);

        assertNotEquals(baseline, tamperedContent);
        assertNotEquals(baseline, tamperedTarget);
        assertNotEquals(baseline, tamperedAction);
        assertNotEquals(baseline, tamperedVersion);
    }

    @Test
    @DisplayName("风险策略：写操作 / 需审批 / 资源域 均由全局工具定义数据驱动")
    void toolRiskPolicy() {
        ToolDefinitionView createNote = new ToolDefinitionView("kb.create_note", "1.0.0", "kb",
                "MEDIUM", "KEYED_IDEMPOTENT", Map.of(), Map.of());
        ToolDefinitionView search = new ToolDefinitionView("kb.search", "1.0.0", "kb",
                "LOW", "IDEMPOTENT", Map.of(), Map.of());
        ToolDefinitionView readMeta = new ToolDefinitionView("file.read_meta", "1.0.0", "file",
                "LOW", "IDEMPOTENT", Map.of(), Map.of());

        assertTrue(createNote.writeOperation(), "KEYED_IDEMPOTENT 属于写操作");
        assertTrue(createNote.requiresApproval(), "MEDIUM 风险必须人工审批");
        assertEquals("KB", createNote.resourceDomain());

        assertFalse(search.writeOperation(), "IDEMPOTENT 属于只读操作");
        assertFalse(search.requiresApproval(), "LOW 风险无需审批");
        assertEquals("FILE", readMeta.resourceDomain());
    }
}
