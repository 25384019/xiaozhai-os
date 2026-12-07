package com.xiaozhaios.extension.dto;

import java.util.Map;

/**
 * GET /api/v1/extensions/tools 与 PATCH /api/v1/extensions/tools/{toolKey} 的响应项。
 * 字段严格对齐 OpenAPI（toolKey / toolVersion / enabled / riskLevel / inputSchema / outputSchema）。
 */
public record ToolCatalogItem(
        String toolKey,
        String toolVersion,
        boolean enabled,
        String riskLevel,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema
) {
}
