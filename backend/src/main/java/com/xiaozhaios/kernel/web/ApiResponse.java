package com.xiaozhaios.kernel.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Unified success response wrapper for endpoints using envelope format.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
        String code,
        String message,
        T data,
        String traceId,
        Instant timestamp
) {
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("OK", "success", data, TraceIdFilter.currentTraceId(), Instant.now());
    }

    public static ApiResponse<Void> ok() {
        return ok(null);
    }
}
