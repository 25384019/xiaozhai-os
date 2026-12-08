package com.xiaozhaios.core.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.core.entity.ProdTimerSession;
import com.xiaozhaios.core.mapper.ProdTimerSessionMapper;
import com.xiaozhaios.kernel.port.in.TimerNotificationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 计时器到期收尾：状态推进 + 服务端通知，原子且幂等（AC-TOOL-002）。
 *
 * <p>为什么单独一个 Bean、并用 {@link Propagation#REQUIRES_NEW}：
 * 调用方（{@link TimerService#patch}）在「推进到 COMPLETED」之后还要执行
 * PAUSE / RESUME / CANCEL 等动作，而非法动作会抛 409。如果收尾与动作共用同一个事务，
 * 一次 409 就会把「已到期 + 已发提醒」整体回滚，用户会在下次读取时再收到一次提醒，
 * 或者出现「已到点但通知永远发不出去」。独立事务保证：到期收尾一旦成功就落定，
 * 后续动作失败只影响动作本身。</p>
 *
 * <p>同时，收尾内部「条件更新 + 写通知」仍在同一事务里：
 * 写通知失败 → 整体回滚，计时器保持 RUNNING，下次读取自然重试，不会丢提醒。</p>
 */
@Service
public class TimerCompletionService {

    private static final Logger log = LoggerFactory.getLogger(TimerCompletionService.class);

    private final ProdTimerSessionMapper timerMapper;
    private final ObjectProvider<TimerNotificationPort> notificationPortProvider;

    public TimerCompletionService(ProdTimerSessionMapper timerMapper,
                                  ObjectProvider<TimerNotificationPort> notificationPortProvider) {
        this.timerMapper = timerMapper;
        this.notificationPortProvider = notificationPortProvider;
    }

    /**
     * 若计时器 RUNNING 且已过 endAtUtc，则推进为 COMPLETED 并写入一条结束通知。
     *
     * @return 收尾后的最新会话（未到期时原样返回）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ProdTimerSession completeIfExpired(ProdTimerSession session) {
        if (session == null || !"RUNNING".equals(session.getStatus()) || session.getEndAtUtc() == null) {
            return session;
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (session.getEndAtUtc().isAfter(now)) {
            return session;
        }
        // 条件更新：只有把 RUNNING 改成 COMPLETED 的那一个请求（影响行数 = 1）负责写通知，
        // 并发/多节点下不会各写一条。
        int updated = timerMapper.update(null, Wrappers.<ProdTimerSession>lambdaUpdate()
                .eq(ProdTimerSession::getTimerId, session.getTimerId())
                .eq(ProdTimerSession::getStatus, "RUNNING")
                .set(ProdTimerSession::getStatus, "COMPLETED")
                .set(ProdTimerSession::getNotifiedAt, now)
                .set(ProdTimerSession::getRemainingSec, 0)
                .set(ProdTimerSession::getUpdatedAt, now));
        if (updated <= 0) {
            // 另一个请求/节点已经完成：以库内最新状态为准，避免把 RUNNING 当结果返回
            ProdTimerSession latest = timerMapper.selectById(session.getTimerId());
            return latest != null ? latest : session;
        }
        session.setStatus("COMPLETED");
        session.setNotifiedAt(now);
        session.setRemainingSec(0);
        session.setUpdatedAt(now);
        publishCompletionNotification(session);
        return session;
    }

    /**
     * 写入「计时结束」服务端通知（幂等）。
     *
     * <p>通知端口由 task 模块实现并在运行时注入；未装配（例如裁剪部署）时只记 WARN，
     * 不阻断计时器状态推进。端口内部用 {@code ws_notification(owner_id, dedupe_key)}
     * 唯一键保证同一计时器只产生一条提醒。</p>
     */
    private void publishCompletionNotification(ProdTimerSession session) {
        TimerNotificationPort port = notificationPortProvider.getIfAvailable();
        if (port == null) {
            log.warn("计时结束通知端口未装配，跳过服务端通知 [timerId={}]", session.getTimerId());
            return;
        }
        int durationSec = session.getDurationSec() == null ? 0 : session.getDurationSec();
        port.notifyTimerCompleted(session.getOwnerId(), session.getTimerId(),
                session.getMode(), durationSec);
    }
}