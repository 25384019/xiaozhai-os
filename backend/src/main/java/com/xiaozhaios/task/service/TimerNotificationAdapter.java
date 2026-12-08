package com.xiaozhaios.task.service;

import com.xiaozhaios.kernel.port.in.TimerNotificationPort;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * {@link TimerNotificationPort} 的 task 模块实现（AC-TOOL-002）。
 *
 * <p>复用 {@link TaskNotificationService#publishDeduped} 的既有去重机制：
 * {@code dedupe_key = timer:{timerId}:COMPLETED}，命中
 * {@code ws_notification} 的 {@code uk(owner_id, dedupe_key)} 唯一键，
 * 因此「计时结束」在同一用户下最多只有一条实体，重复触发不会产生第二条。</p>
 */
@Component
public class TimerNotificationAdapter implements TimerNotificationPort {

    /** ws_notification.source_type 枚举值（见 schema 注释：TASK | APPROVAL | TIMER | SYSTEM）。 */
    private static final String SOURCE_TYPE_TIMER = "TIMER";

    private final TaskNotificationService notificationService;

    public TimerNotificationAdapter(TaskNotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Override
    public boolean notifyTimerCompleted(String ownerId, String timerId, String mode, int durationSec) {
        if (ownerId == null || ownerId.isBlank() || timerId == null || timerId.isBlank()) {
            return false;
        }
        String dedupeKey = dedupeKeyOf(timerId);
        String title = "计时结束";
        String summary = "「" + modeLabel(mode) + "」已到点，时长 " + humanDuration(durationSec)
                + "。计时号 " + timerId;
        return notificationService.publishDeduped(
                ownerId, dedupeKey, SOURCE_TYPE_TIMER, timerId, title, summary);
    }

    /** 计时结束事件的去重键：同一计时器同一结束事件只允许一条通知。 */
    public static String dedupeKeyOf(String timerId) {
        return "timer:" + timerId + ":COMPLETED";
    }

    private static String modeLabel(String mode) {
        return "POMODORO".equalsIgnoreCase(mode) ? "番茄钟" : "倒计时";
    }

    private static String humanDuration(int durationSec) {
        int safe = Math.max(durationSec, 0);
        if (safe >= 60 && safe % 60 == 0) {
            return String.format(Locale.ROOT, "%d 分钟", safe / 60);
        }
        return safe + " 秒";
    }
}
