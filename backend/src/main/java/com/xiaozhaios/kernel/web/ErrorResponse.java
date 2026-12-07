package com.xiaozhaios.kernel.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * OpenAPI-aligned ErrorResponse schema.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        String code,
        String message,
        String traceId,
        boolean retryable,
        Integer retryAfterSeconds,
        String userAction,
        Map<String, Object> details
) {
    public static ErrorResponse of(String code, String message, String traceId, boolean retryable) {
        return new ErrorResponse(code, message, traceId, retryable, null, null, null);
    }
}
