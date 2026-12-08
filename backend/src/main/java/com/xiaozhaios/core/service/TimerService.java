package com.xiaozhaios.core.service;

import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.entity.ProdTimerSession;
import com.xiaozhaios.core.mapper.ProdTimerSessionMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/**
 * 持久化番茄钟 / 倒计时：以 UTC endAtUtc 为唯一事实来源，前端据此校准本地计时。
 *
 * <p>AC-TOOL-002：计时到点除了把状态推进为 {@code COMPLETED}，还必须通过
 * {@link com.xiaozhaios.kernel.port.in.TimerNotificationPort} 在服务端落一条
 * {@code ws_notification}，让「结束事件」有可见实体、可端到端验证「只提醒一次」。</p>
 *
 * <p>「只提醒一次」的三层保证：</p>
 * <ol>
 *   <li>状态推进是条件更新（{@code WHERE status = 'RUNNING'}），并发/多节点只有一个请求
 *       能把行数改成 1，其余读到 0 不会触发通知；</li>
 *   <li>收尾在 {@link TimerCompletionService} 的独立事务里完成（{@code REQUIRES_NEW}）：
 *       写通知失败会整体回滚、计时器保持 RUNNING，下次读取自然重试；
 *       而调用方后续的 PAUSE/RESUME/CANCEL 动作失败只影响动作本身，不会把已发出的提醒回滚掉；</li>
 *   <li>通知落库本身按 {@code (owner_id, dedupe_key)} 唯一键幂等，
 *       重复触发也不会产生第二条（见 {@code TimerNotificationAdapter}）。</li>
 * </ol>
 */
@Service
public class TimerService {

    private final ProdTimerSessionMapper timerMapper;
    private final TimerCompletionService completionService;

    public TimerService(ProdTimerSessionMapper timerMapper,
                        TimerCompletionService completionService) {
        this.timerMapper = timerMapper;
        this.completionService = completionService;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    @Transactional
    public CoreDtos.TimerCreateResponse create(String ownerId, CoreDtos.TimerCreateRequest request) {
        if (request == null || request.durationSec() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "durationSec 必填");
        }
        String mode = request.mode() == null ? "" : request.mode().toUpperCase(Locale.ROOT);
        if (!List.of("POMODORO", "COUNTDOWN").contains(mode)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "mode 必须是 POMODORO 或 COUNTDOWN");
        }
        int duration = request.durationSec();
        if (duration < 1 || duration > 86400) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "durationSec 需在 1~86400 之间");
        }
        LocalDateTime now = utcNow();
        ProdTimerSession session = new ProdTimerSession();
        session.setTimerId(IdGenerator.nextId("tmr_"));
        session.setOwnerId(ownerId);
        session.setMode(mode);
        session.setDurationSec(duration);
        session.setStartedAtUtc(now);
        session.setEndAtUtc(now.plusSeconds(duration));
        session.setStatus("RUNNING");
        timerMapper.insert(session);
        return new CoreDtos.TimerCreateResponse(session.getTimerId(),
                session.getEndAtUtc().toInstant(ZoneOffset.UTC), session.getStatus());
    }

    @Transactional
    public CoreDtos.TimerView get(String ownerId, String timerId) {
        ProdTimerSession session = requireOwned(ownerId, timerId);
        session = completionService.completeIfExpired(session);
        return toView(session);
    }

    @Transactional
    public CoreDtos.TimerView patch(String ownerId, String timerId, CoreDtos.TimerActionRequest request) {
        if (request == null || request.action() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "action 必填");
        }
        String action = request.action().toUpperCase(Locale.ROOT);
        ProdTimerSession session = completionService.completeIfExpired(requireOwned(ownerId, timerId));
        LocalDateTime now = utcNow();

        switch (action) {
            case "PAUSE" -> {
                if (!"RUNNING".equals(session.getStatus())) {
                    throw new BizException(ErrorCode.CONFLICT, "仅 RUNNING 状态可暂停");
                }
                int remaining = remainingSeconds(session, now);
                timerMapper.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ProdTimerSession>lambdaUpdate()
                        .eq(ProdTimerSession::getTimerId, timerId)
                        .set(ProdTimerSession::getStatus, "PAUSED")
                        .set(ProdTimerSession::getEndAtUtc, null)
                        .set(ProdTimerSession::getRemainingSec, remaining)
                        .set(ProdTimerSession::getUpdatedAt, now));
                session.setStatus("PAUSED");
                session.setEndAtUtc(null);
                session.setRemainingSec(remaining);
            }
            case "RESUME" -> {
                if (!"PAUSED".equals(session.getStatus())) {
                    throw new BizException(ErrorCode.CONFLICT, "仅 PAUSED 状态可恢复");
                }
                int remaining = session.getRemainingSec() == null ? 0 : session.getRemainingSec();
                LocalDateTime endAt = now.plusSeconds(remaining);
                timerMapper.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ProdTimerSession>lambdaUpdate()
                        .eq(ProdTimerSession::getTimerId, timerId)
                        .set(ProdTimerSession::getStatus, "RUNNING")
                        .set(ProdTimerSession::getEndAtUtc, endAt)
                        .set(ProdTimerSession::getRemainingSec, null)
                        .set(ProdTimerSession::getUpdatedAt, now));
                session.setStatus("RUNNING");
                session.setEndAtUtc(endAt);
                session.setRemainingSec(null);
            }
            case "CANCEL" -> {
                // 已终结的计时器不再改状态：否则「到期通知已发出」随后又变成 CANCELLED，
                // 用户看到的结束原因与实际发生的事件不一致。
                if ("CANCELLED".equals(session.getStatus()) || "COMPLETED".equals(session.getStatus())) {
                    return toView(session);
                }
                int remaining = remainingSeconds(session, now);
                timerMapper.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ProdTimerSession>lambdaUpdate()
                        .eq(ProdTimerSession::getTimerId, timerId)
                        .set(ProdTimerSession::getStatus, "CANCELLED")
                        .set(ProdTimerSession::getEndAtUtc, null)
                        .set(ProdTimerSession::getRemainingSec, remaining)
                        .set(ProdTimerSession::getUpdatedAt, now));
                session.setStatus("CANCELLED");
                session.setEndAtUtc(null);
                session.setRemainingSec(remaining);
            }
            default -> throw new BizException(ErrorCode.VALIDATION_ERROR, "action 必须是 PAUSE / RESUME / CANCEL");
        }
        return toView(session);
    }

    private int remainingSeconds(ProdTimerSession session, LocalDateTime now) {
        if (session.getEndAtUtc() == null) {
            return session.getRemainingSec() == null ? 0 : session.getRemainingSec();
        }
        long seconds = Duration.between(now, session.getEndAtUtc()).getSeconds();
        if (seconds < 0) {
            return 0;
        }
        return (int) Math.min(seconds, Integer.MAX_VALUE);
    }

    private ProdTimerSession requireOwned(String ownerId, String timerId) {
        ProdTimerSession session = timerId == null ? null : timerMapper.selectById(timerId);
        if (session == null || !ownerId.equals(session.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return session;
    }

    private CoreDtos.TimerView toView(ProdTimerSession session) {
        return new CoreDtos.TimerView(
                session.getTimerId(),
                session.getStatus(),
                session.getEndAtUtc() == null ? null : session.getEndAtUtc().toInstant(ZoneOffset.UTC),
                session.getRemainingSec()
        );
    }
}