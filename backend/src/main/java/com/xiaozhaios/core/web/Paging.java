package com.xiaozhaios.core.web;

import java.util.List;

/**
 * 统一的游标分页工具（P0 演示规模下取内存切片，cursor 即 offset 的字符串形式）。
 */
public final class Paging {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    private Paging() {
    }

    public static <T> PageResponse<T> slice(List<T> all, String cursor, Integer limit) {
        int size = limit == null ? DEFAULT_SIZE : Math.max(1, Math.min(limit, MAX_SIZE));
        int offset = 0;
        if (cursor != null && !cursor.isBlank()) {
            try {
                offset = Integer.parseInt(cursor.trim());
            } catch (NumberFormatException ignored) {
                offset = 0;
            }
        }
        if (offset < 0) {
            offset = 0;
        }
        int safeOffset = Math.min(offset, all.size());
        int end = Math.min(all.size(), safeOffset + size);
        List<T> items = all.subList(safeOffset, end);
        boolean hasMore = end < all.size();
        String nextCursor = hasMore ? String.valueOf(end) : null;
        return new PageResponse<>(items, nextCursor, hasMore, (long) all.size());
    }
}
