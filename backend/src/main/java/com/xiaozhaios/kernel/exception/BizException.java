package com.xiaozhaios.kernel.exception;

import java.util.Map;

public class BizException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Integer retryAfterSeconds;
    private final String userAction;
    private final Map<String, Object> details;

    public BizException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage(), null, null, null);
    }

    public BizException(ErrorCode errorCode, String message) {
        this(errorCode, message, null, null, null);
    }

    public BizException(ErrorCode errorCode, String message, Integer retryAfterSeconds,
                        String userAction, Map<String, Object> details) {
        super(message != null ? message : errorCode.getDefaultMessage());
        this.errorCode = errorCode;
        this.retryAfterSeconds = retryAfterSeconds;
        this.userAction = userAction;
        this.details = details;
    }

    public static BizException notFoundOrUnauthorized() {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND_OR_UNAUTHORIZED);
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public String getUserAction() {
        return userAction;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
