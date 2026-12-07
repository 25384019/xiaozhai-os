package com.xiaozhaios.provider.dto;

import java.util.List;

/**
 * 统一游标分页响应体：{@code {items,nextCursor,hasMore,total}}。
 */
public record PageResult<T>(
        List<T> items,
        String nextCursor,
        boolean hasMore,
        Long total
) {
    public static <T> PageResult<T> of(List<T> items, int offset, int limit, long total) {
        boolean hasMore = (long) offset + items.size() < total;
        String nextCursor = hasMore ? String.valueOf((long) offset + items.size()) : null;
        return new PageResult<>(items, nextCursor, hasMore, total);
    }

    public static <T> PageResult<T> single(List<T> items) {
        return new PageResult<>(items, null, false, (long) items.size());
    }
}
