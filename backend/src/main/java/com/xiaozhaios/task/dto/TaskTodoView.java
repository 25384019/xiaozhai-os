package com.xiaozhaios.task.dto;

import java.time.OffsetDateTime;

/**
 * 普通待办视图（GET/POST/PATCH /api/v1/tasks/todos 的响应项）。
 */
public record TaskTodoView(
        String todoId,
        String title,
        OffsetDateTime dueAt,
        String status
) {
}
