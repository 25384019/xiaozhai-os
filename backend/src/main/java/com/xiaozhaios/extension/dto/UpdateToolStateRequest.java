package com.xiaozhaios.extension.dto;

/**
 * PATCH /api/v1/extensions/tools/{toolKey} 请求体：{toolVersion, enabled}。
 */
public record UpdateToolStateRequest(
        String toolVersion,
        Boolean enabled
) {
}
