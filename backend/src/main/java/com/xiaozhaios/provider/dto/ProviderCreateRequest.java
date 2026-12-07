package com.xiaozhaios.provider.dto;

/**
 * 创建供应商配置请求，对齐 OpenAPI {@code POST /api/v1/providers} 请求体。
 * {@code apiKey} 为 writeOnly 字段，仅用于服务端加密入库，绝不回显。
 */
public record ProviderCreateRequest(
        String name,
        String baseUrl,
        String apiKey,
        String defaultModel,
        Boolean isMock
) {
}
