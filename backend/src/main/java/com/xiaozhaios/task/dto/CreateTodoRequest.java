package com.xiaozhaios.task.dto;

/**
 * POST /api/v1/tasks/todos 请求体：{title, dueAt}。dueAt 接受 ISO-8601（含时区）。
 */
public record CreateTodoRequest(
        String title,
        String dueAt
) {
}
