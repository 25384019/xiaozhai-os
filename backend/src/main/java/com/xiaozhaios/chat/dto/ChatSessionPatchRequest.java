package com.xiaozhaios.chat.dto;

import java.util.List;

/**
 * 编辑会话请求：可改标题 / 模式 / 绑定知识库 / 当前供应商与模型。
 * {@code kbIds} 与 {@code boundKbIds} 等价（兼容两种命名）。
 */
public record ChatSessionPatchRequest(
        String title,
        String mode,
        String providerId,
        String model,
        List<String> kbIds,
        List<String> boundKbIds
) {
    public List<String> effectiveKbIds() {
        return kbIds != null ? kbIds : boundKbIds;
    }
}
