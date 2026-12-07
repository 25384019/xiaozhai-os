package com.xiaozhaios.extension.dto;

import java.util.Map;

/**
 * 工具定义的只读视图（供 Agent 执行器判断风险等级 / 是否需要审批 / 是否为写操作）。
 *
 * <p>写操作判定完全数据驱动：`idempotent_mode != IDEMPOTENT` 即视为有副作用的写操作；
 * `risk_level in (MEDIUM, HIGH)` 即视为必须人工审批的高风险动作。</p>
 */
public record ToolDefinitionView(
        String toolKey,
        String toolVersion,
        String ownerAppKey,
        String riskLevel,
        String idempotentMode,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema
) {

    /** 是否写操作（有外部副作用）。 */
    public boolean writeOperation() {
        return !"IDEMPOTENT".equalsIgnoreCase(idempotentMode);
    }

    /** 是否需要人工审批（高风险/MEDIUM 写操作）。 */
    public boolean requiresApproval() {
        return "HIGH".equalsIgnoreCase(riskLevel) || "MEDIUM".equalsIgnoreCase(riskLevel);
    }

    /** 资源域：kb / file / task。 */
    public String resourceDomain() {
        if (toolKey == null) {
            return "GENERAL";
        }
        int dot = toolKey.indexOf('.');
        return dot > 0 ? toolKey.substring(0, dot).toUpperCase() : "GENERAL";
    }
}
