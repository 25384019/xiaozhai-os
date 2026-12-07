package com.xiaozhaios.task.dto;

import java.time.Instant;

/**
 * 任务通知中心条目（task 模块增强视图）。
 *
 * <p>core 模块的 {@code GET /workspace/notifications} 只返回
 * {@code notificationId/title/summary/isRead/createdAt}，前端无法据此显示类型图标、
 * 也无法跳转到对应任务。任务通知在 {@code ws_notification} 里本来就有
 * {@code source_type / source_id / dedupe_key}，这里如实透出，供通知中心渲染。</p>
 *
 * @param notificationId 通知 ID（前缀 ntf_）
 * @param sourceType     来源类型：TASK（本模块只产生 TASK）
 * @param sourceId       来源对象 ID：taskRunId
 * @param eventKey       事件键：SUCCEEDED / PARTIAL / FAILED / CANCELLED /
 *                       WAITING_APPROVAL / WAITING_CLARIFICATION / PENDING_RECONCILE
 * @param title          标题
 * @param summary        摘要
 * @param isRead         是否已读
 * @param createdAt      创建时间（UTC）
 */
public record TaskNotificationView(
        String notificationId,
        String sourceType,
        String sourceId,
        String eventKey,
        String title,
        String summary,
        boolean isRead,
        Instant createdAt
) {
}
