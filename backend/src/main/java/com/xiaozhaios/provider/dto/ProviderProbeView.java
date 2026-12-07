package com.xiaozhaios.provider.dto;

/**
 * 连通性探测响应，对齐 OpenAPI {@code POST /api/v1/providers/{providerId}/probe}。
 */
public record ProviderProbeView(
        String status,
        long latencyMs,
        ProbeCapabilities capabilities
) {
}
