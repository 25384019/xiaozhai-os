package com.xiaozhaios.task.dto;

/**
 * PATCH /api/v1/tasks/todos/{todoId} 请求体：{title?, dueAt?, status?}。
 * status 仅允许 OPEN / DONE（勾选 DONE 绝不触发 AI）。
 */
public record UpdateTodoRequest(
        String title,
        String dueAt,
        String status
) {
}
