package com.xiaozhaios.core.web;

import java.util.List;

/**
 * 统一列表响应体：{items, nextCursor, hasMore, total}
 * 注意：项目约定响应体就是 OpenAPI 对象本身，不额外包 ApiResponse。
 */
public record PageResponse<T>(
        List<T> items,
        String nextCursor,
        boolean hasMore,
        Long total
) {
    public static <T> PageResponse<T> of(List<T> items) {
        return new PageResponse<>(items, null, false, (long) items.size());
    }

    public static <T> PageResponse<T> single(List<T> items, Long total) {
        return new PageResponse<>(items, null, false, total);
    }
}
