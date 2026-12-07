package com.xiaozhaios.provider.dto;

/**
 * 供应商配置视图，严格对齐 OpenAPI {@code ProviderConfigView}。
 * 仅回显掩码 {@code maskedKey}，绝不下发明文密钥。
 */
public record ProviderConfigView(
        String providerId,
        String name,
        String baseUrl,
        String maskedKey,
        String defaultModel,
        Boolean isMock,
        String status
) {
}
