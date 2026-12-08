package com.xiaozhaios.kb.vector;

/**
 * Qdrant 不可用（连接失败 / 非 2xx / 超时）时抛出的异常。调用方据此降级为关键词检索。
 */
public class QdrantUnavailableException extends RuntimeException {

    public QdrantUnavailableException(String message) {
        super(message);
    }

    public QdrantUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
