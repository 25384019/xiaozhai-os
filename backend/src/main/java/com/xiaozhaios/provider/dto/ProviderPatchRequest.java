package com.xiaozhaios.provider.dto;

/**
 * 编辑供应商配置请求，对齐 OpenAPI {@code PATCH /api/v1/providers/{providerId}}。
 * 未重填 {@code apiKey} 时保留原密文凭据。
 */
public record ProviderPatchRequest(
        String name,
        String baseUrl,
        String apiKey,
        String defaultModel,
        Boolean enabled
) {
}
