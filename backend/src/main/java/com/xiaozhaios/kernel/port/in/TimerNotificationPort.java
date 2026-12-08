package com.xiaozhaios.kernel.port.in;

/**
 * 计时器 → 通知中心的端口（AC-TOOL-002）。
 *
 * <p>背景：{@code core.TimerService} 到期时只把 {@code prod_timer_session} 置为
 * {@code COMPLETED} 并写 {@code notified_at}，没有写入 {@code ws_notification}，
 * 服务端因此没有「提醒实体」，「只提醒一次」也无法端到端验证。</p>
 *
 * <p>实现方（{@code task} 模块）必须复用既有 {@code ws_notification}
 * 的 {@code (owner_id, dedupe_key)} 唯一键做幂等：同一计时器同一结束事件
 * 无论被触发多少次，只允许存在一条通知。方法必须幂等，重复调用返回
 * {@code false} 且不新增行。</p>
 */
public interface TimerNotificationPort {

    /**
     * 写入「计时结束」通知（幂等）。
     *
     * @return {@code true} 表示本次真正新建了一条通知实体；
     *         {@code false} 表示此前已存在（去重命中），未新增
     */
    boolean notifyTimerCompleted(String ownerId, String timerId, String mode, int durationSec);
}
