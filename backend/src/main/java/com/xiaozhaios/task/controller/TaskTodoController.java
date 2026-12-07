package com.xiaozhaios.task.controller;

import com.xiaozhaios.task.dto.CreateTodoRequest;
import com.xiaozhaios.task.dto.TaskTodoView;
import com.xiaozhaios.task.dto.UpdateTodoRequest;
import com.xiaozhaios.task.service.TaskTodoService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 普通待办接口：GET/POST /api/v1/tasks/todos、PATCH /api/v1/tasks/todos/{todoId}。
 *
 * <p>勾选 DONE 只改本表，绝不触发 AI（不建 task_run / agent_run）。</p>
 */
@RestController
@RequestMapping("/api/v1/tasks/todos")
public class TaskTodoController {

    private final TaskTodoService todoService;

    public TaskTodoController(TaskTodoService todoService) {
        this.todoService = todoService;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(value = "cursor", required = false) String cursor,
                                    @RequestParam(value = "limit", required = false) Integer limit,
                                    @RequestParam(value = "status", required = false) String status) {
        return todoService.list(cursor, limit, status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TaskTodoView create(@RequestBody(required = false) CreateTodoRequest request) {
        return todoService.create(request);
    }

    @PatchMapping("/{todoId}")
    public TaskTodoView update(@PathVariable("todoId") String todoId,
                               @RequestBody(required = false) UpdateTodoRequest request) {
        return todoService.update(todoId, request);
    }
}
