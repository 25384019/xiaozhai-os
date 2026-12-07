package com.xiaozhaios.provider.dto;

/**
 * 能力探测结果中的能力分项，取值 VERIFIED | UNKNOWN | UNSUPPORTED。
 */
public record ProbeCapabilities(
        String streaming,
        String tools,
        String vision
) {
    public static ProbeCapabilities from(java.util.Map<String, String> caps) {
        if (caps == null) {
            return new ProbeCapabilities("UNKNOWN", "UNKNOWN", "UNKNOWN");
        }
        return new ProbeCapabilities(
                caps.getOrDefault("streaming", "UNKNOWN"),
                caps.getOrDefault("tools", "UNKNOWN"),
                caps.getOrDefault("vision", "UNKNOWN")
        );
    }
}
