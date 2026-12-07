package com.xiaozhaios.task.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.dto.CreateTodoRequest;
import com.xiaozhaios.task.dto.TaskTodoView;
import com.xiaozhaios.task.dto.UpdateTodoRequest;
import com.xiaozhaios.task.entity.TaskManualTodo;
import com.xiaozhaios.task.mapper.TaskManualTodoMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 普通人工待办服务。
 *
 * <p><b>产品红线</b>：本服务只读写 task_manual_todo，
 * 既不调用模型、也不创建 task_run / agent_run —— 勾选完成绝不触发 AI。</p>
 */
@Service
public class TaskTodoService {

    private final TaskManualTodoMapper todoMapper;

    public TaskTodoService(TaskManualTodoMapper todoMapper) {
        this.todoMapper = todoMapper;
    }

    public Map<String, Object> list(String cursor, Integer limit, String status) {
        String ownerId = CurrentUserContext.requireUserId();
        int pageSize = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        int offset = parseCursor(cursor);

        LambdaQueryWrapper<TaskManualTodo> countWrapper = new LambdaQueryWrapper<TaskManualTodo>()
                .eq(TaskManualTodo::getOwnerId, ownerId);
        if (status != null && !status.isBlank()) {
            countWrapper.eq(TaskManualTodo::getStatus, status.trim().toUpperCase());
        }
        long total = todoMapper.selectCount(countWrapper);

        LambdaQueryWrapper<TaskManualTodo> queryWrapper = new LambdaQueryWrapper<TaskManualTodo>()
                .eq(TaskManualTodo::getOwnerId, ownerId);
        if (status != null && !status.isBlank()) {
            queryWrapper.eq(TaskManualTodo::getStatus, status.trim().toUpperCase());
        }
        queryWrapper.orderByDesc(TaskManualTodo::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + offset);

        List<TaskManualTodo> rows = todoMapper.selectList(queryWrapper);
        List<TaskTodoView> items = new ArrayList<>(rows.size());
        for (TaskManualTodo row : rows) {
            items.add(toView(row));
        }
        boolean hasMore = offset + pageSize < total;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", hasMore ? String.valueOf(offset + pageSize) : null);
        body.put("hasMore", hasMore);
        body.put("total", total);
        return body;
    }

    public TaskTodoView create(CreateTodoRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        String title = request == null ? null : request.title();
        if (title == null || title.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "title 不能为空");
        }
        if (title.length() > 255) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "title 长度不能超过 255");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        TaskManualTodo todo = new TaskManualTodo();
        todo.setTodoId(IdGenerator.nextId("tdo_"));
        todo.setOwnerId(ownerId);
        todo.setTitle(title.trim());
        todo.setDueAt(parseDateTime(request.dueAt()));
        todo.setStatus("OPEN");
        todo.setCreatedAt(now);
        todo.setUpdatedAt(now);
        todoMapper.insert(todo);
        return toView(todo);
    }

    public TaskTodoView update(String todoId, UpdateTodoRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        TaskManualTodo todo = todoMapper.selectById(todoId);
        if (todo == null || !ownerId.equals(todo.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        if (request.title() != null) {
            String title = request.title().trim();
            if (title.isEmpty() || title.length() > 255) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "title 长度必须为 1~255");
            }
            todo.setTitle(title);
        }
        if (request.dueAt() != null) {
            todo.setDueAt(parseDateTime(request.dueAt()));
        }
        if (request.status() != null) {
            String status = request.status().trim().toUpperCase();
            if (!"OPEN".equals(status) && !"DONE".equals(status)) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "status 只允许 OPEN 或 DONE");
            }
            todo.setStatus(status);
        }
        todo.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        todoMapper.updateById(todo);
        return toView(todo);
    }

    private TaskTodoView toView(TaskManualTodo todo) {
        return new TaskTodoView(todo.getTodoId(), todo.getTitle(),
                todo.getDueAt() == null ? null : todo.getDueAt().atOffset(ZoneOffset.UTC),
                todo.getStatus());
    }

    private static int parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(cursor.trim()));
        } catch (NumberFormatException ex) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "cursor 非法");
        }
    }

    /** 兼容 "2026-12-07T10:00:00Z" / "2026-12-07T10:00:00+08:00" / "2026-12-07T10:00" 三种写法。 */
    static LocalDateTime parseDateTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        try {
            return java.time.OffsetDateTime.parse(text)
                    .atZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (RuntimeException ignored) {
            // fall through
        }
        try {
            return java.time.Instant.parse(text).atOffset(ZoneOffset.UTC).toLocalDateTime();
        } catch (RuntimeException ignored) {
            // fall through
        }
        try {
            return LocalDateTime.parse(text);
        } catch (RuntimeException ex) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "时间格式非法：" + raw);
        }
    }
}
