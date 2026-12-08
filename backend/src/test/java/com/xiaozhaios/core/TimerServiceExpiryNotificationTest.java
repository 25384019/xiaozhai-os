package com.xiaozhaios.core;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.entity.ProdTimerSession;
import com.xiaozhaios.core.mapper.ProdTimerSessionMapper;
import com.xiaozhaios.core.service.TimerCompletionService;
import com.xiaozhaios.core.service.TimerService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.TimerNotificationPort;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AC-TOOL-002 单测：计时器到期必须写服务端通知，且同一个计时器只提醒一次。
 *
 * <p>验证点：</p>
 * <ol>
 *   <li>RUNNING 且已过期 → 条件更新把状态推进为 COMPLETED，并调用通知端口一次；</li>
 *   <li>再次读取（已是 COMPLETED）→ 不再重复提醒；</li>
 *   <li>并发/多节点下条件更新影响行数为 0（别人完成了）→ 本实例不写通知；</li>
 *   <li>未到期 / 已取消 → 不写通知；</li>
 *   <li>通知写入失败 → 异常上抛（收尾事务回滚，计时器保持 RUNNING，下次读取重试）；</li>
 *   <li>到期后紧跟一个非法动作（PAUSE 得到 409）：收尾已在独立事务里提交，
 *       通知不会被动作的失败回滚掉。</li>
 * </ol>
 *
 * <p>{@code REQUIRES_NEW} 的真实回滚隔离由
 * {@code com.xiaozhaios.chat.ChatAgentTaskIntegrationTest} 在独立 schema 上验证。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TimerServiceExpiryNotificationTest {

    private static final String OWNER = "usr_timerfix";
    private static final String TIMER = "tmr_45min";

    @Mock
    private ProdTimerSessionMapper timerMapper;
    @Mock
    private ObjectProvider<TimerNotificationPort> notificationProvider;
    @Mock
    private TimerNotificationPort notificationPort;

    private TimerService timerService;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ProdTimerSession.class);
    }

    @BeforeEach
    void setUp() {
        when(notificationProvider.getIfAvailable()).thenReturn(notificationPort);
        TimerCompletionService completionService =
                new TimerCompletionService(timerMapper, notificationProvider);
        timerService = new TimerService(timerMapper, completionService);
    }

    @Test
    @DisplayName("45 分钟计时到期：状态推进为 COMPLETED 且写入一条结束通知")
    void expiredTimerCompletesAndNotifiesOnce() {
        ProdTimerSession running = session("RUNNING", LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), 2700);
        when(timerMapper.selectById(TIMER)).thenReturn(running);
        when(timerMapper.update(isNull(), any())).thenReturn(1);
        when(notificationPort.notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700)).thenReturn(true);

        CoreDtos.TimerView view = timerService.get(OWNER, TIMER);

        assertEquals("COMPLETED", view.status());
        verify(timerMapper, times(1)).update(isNull(), any());
        verify(notificationPort, times(1)).notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700);
    }

    @Test
    @DisplayName("再次读取已完成的计时器：不产生第二条提醒")
    void secondReadDoesNotNotifyAgain() {
        ProdTimerSession completed = session("COMPLETED",
                LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5), 2700);
        completed.setNotifiedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5));
        completed.setRemainingSec(0);
        when(timerMapper.selectById(TIMER)).thenReturn(completed);

        CoreDtos.TimerView view = timerService.get(OWNER, TIMER);

        assertEquals("COMPLETED", view.status());
        verify(timerMapper, never()).update(isNull(), any());
        verify(notificationPort, never()).notifyTimerCompleted(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("并发下别的节点已完成（条件更新影响 0 行）：本实例不写通知")
    void concurrentCompletionDoesNotNotify() {
        ProdTimerSession running = session("RUNNING", LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), 2700);
        ProdTimerSession completed = session("COMPLETED",
                LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), 2700);
        completed.setNotifiedAt(LocalDateTime.now(ZoneOffset.UTC));
        when(timerMapper.selectById(TIMER)).thenReturn(running, completed);
        when(timerMapper.update(isNull(), any())).thenReturn(0);

        CoreDtos.TimerView view = timerService.get(OWNER, TIMER);

        assertEquals("COMPLETED", view.status(), "必须返回库内最新状态，不能把 RUNNING 当结果");
        verify(notificationPort, never()).notifyTimerCompleted(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("计时未到期：不推进状态、不写通知")
    void runningTimerBeforeDeadlineDoesNotNotify() {
        ProdTimerSession running = session("RUNNING", LocalDateTime.now(ZoneOffset.UTC).plusMinutes(30), 2700);
        when(timerMapper.selectById(TIMER)).thenReturn(running);

        CoreDtos.TimerView view = timerService.get(OWNER, TIMER);

        assertEquals("RUNNING", view.status());
        verify(timerMapper, never()).update(isNull(), any());
        verify(notificationPort, never()).notifyTimerCompleted(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("已取消的计时器：不写通知")
    void cancelledTimerDoesNotNotify() {
        ProdTimerSession cancelled = session("CANCELLED", null, 2700);
        when(timerMapper.selectById(TIMER)).thenReturn(cancelled);

        CoreDtos.TimerView view = timerService.get(OWNER, TIMER);

        assertEquals("CANCELLED", view.status());
        verify(notificationPort, never()).notifyTimerCompleted(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("通知写入失败必须上抛：收尾事务回滚、计时器保持 RUNNING，下次读取重试")
    void notificationFailurePropagatesSoTransactionRollsBack() {
        ProdTimerSession running = session("RUNNING", LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), 2700);
        when(timerMapper.selectById(TIMER)).thenReturn(running);
        when(timerMapper.update(isNull(), any())).thenReturn(1);
        when(notificationPort.notifyTimerCompleted(any(), any(), any(), anyInt()))
                .thenThrow(new IllegalStateException("ws_notification unavailable"));

        assertThrows(IllegalStateException.class, () -> timerService.get(OWNER, TIMER));
        // 异常没有被吞掉；真正的回滚由独立事务代理完成（集成测试验证）
        verify(notificationPort, times(1)).notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700);
    }

    @Test
    @DisplayName("到期后紧跟非法动作（PAUSE → 409）：提醒已独立提交，不会被动作失败回滚")
    void expiryNotificationSurvivesFollowingActionFailure() {
        ProdTimerSession running = session("RUNNING", LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), 2700);
        when(timerMapper.selectById(TIMER)).thenReturn(running);
        when(timerMapper.update(isNull(), any())).thenReturn(1);
        when(notificationPort.notifyTimerCompleted(any(), any(), any(), anyInt())).thenReturn(true);

        BizException ex = assertThrows(BizException.class, () -> timerService.patch(OWNER, TIMER,
                new CoreDtos.TimerActionRequest("PAUSE")));
        assertEquals(ErrorCode.CONFLICT, ex.getErrorCode(), "已完成的任务不能再暂停");
        // 收尾事务（REQUIRES_NEW）已提交：通知只写一次，且不会被 409 一起回滚
        verify(notificationPort, times(1)).notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700);
    }

    @Test
    @DisplayName("已完成的计时器发 CANCEL：保持 COMPLETED，不二次提醒")
    void cancelOnCompletedTimerKeepsCompleted() {
        ProdTimerSession completed = session("COMPLETED",
                LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), 2700);
        completed.setNotifiedAt(LocalDateTime.now(ZoneOffset.UTC));
        completed.setRemainingSec(0);
        when(timerMapper.selectById(TIMER)).thenReturn(completed);

        CoreDtos.TimerView view = timerService.patch(OWNER, TIMER,
                new CoreDtos.TimerActionRequest("CANCEL"));

        assertEquals("COMPLETED", view.status(), "结束事件已发生，不应被后续取消改写");
        verify(timerMapper, never()).update(isNull(), any());
        verify(notificationPort, never()).notifyTimerCompleted(any(), any(), any(), anyInt());
    }

    private static ProdTimerSession session(String status, LocalDateTime endAtUtc, int durationSec) {
        ProdTimerSession session = new ProdTimerSession();
        session.setTimerId(TIMER);
        session.setOwnerId(OWNER);
        session.setMode("COUNTDOWN");
        session.setDurationSec(durationSec);
        session.setStartedAtUtc(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(45));
        session.setEndAtUtc(endAtUtc);
        session.setStatus(status);
        session.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        session.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return session;
    }
}