package com.xiaozhaios.task.controller;

import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.task.service.TaskNotificationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 任务通知中心接口（AC-TASK-007 的 task 模块增强入口）。
 *
 * <p>core 模块已有 {@code GET /workspace/notifications} 与
 * {@code POST /workspace/notifications/{id}/read}，本类**不修改也不替代**它们，
 * 只补两个前端做「通知中心」必需的增强能力：</p>
 * <ul>
 *   <li>{@code GET /api/v1/tasks/notifications} —— 列表额外返回
 *       {@code sourceType/sourceId/eventKey/unreadCount}，前端据此显示类型图标、
 *       未读角标并跳转到 {@code /tasks?runId=}；</li>
 *   <li>{@code POST /api/v1/tasks/notifications/read-all} —— 一键全部已读
 *       （core 只提供单条已读）。</li>
 * </ul>
 * <p>两个路径都是本轮新增的 additive 契约，已在交付报告中登记。</p>
 */
@RestController
@RequestMapping("/api/v1/tasks/notifications")
public class TaskNotificationController {

    private final TaskNotificationService notificationService;

    public TaskNotificationController(TaskNotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(value = "cursor", required = false) String cursor,
                                    @RequestParam(value = "limit", required = false) Integer limit) {
        String ownerId = CurrentUserContext.requireUserId();
        return notificationService.listNotifications(ownerId, cursor, limit);
    }

    @PostMapping("/read-all")
    public Map<String, Object> readAll() {
        String ownerId = CurrentUserContext.requireUserId();
        int updated = notificationService.markAllRead(ownerId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("updated", updated);
        body.put("unreadCount", notificationService.unreadCount(ownerId));
        return body;
    }
}
