package com.xiaozhaios.task;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.xiaozhaios.core.entity.WsNotification;
import com.xiaozhaios.core.mapper.WsNotificationMapper;
import com.xiaozhaios.task.service.TimerNotificationAdapter;
import com.xiaozhaios.task.service.TaskNotificationService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AC-TOOL-002 通知落库单测：计时结束通知复用既有 ws_notification 去重通道，
 * 同一计时器只产生一条实体（幂等）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TimerNotificationPublishTest {

    private static final String OWNER = "usr_timerfix";
    private static final String TIMER = "tmr_45min";

    @Mock
    private WsNotificationMapper notificationMapper;

    private TaskNotificationService notificationService;
    private TimerNotificationAdapter adapter;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, WsNotification.class);
    }

    @BeforeEach
    void setUp() {
        notificationService = new TaskNotificationService(null, notificationMapper, null);
        adapter = new TimerNotificationAdapter(notificationService);
    }

    @Test
    @DisplayName("计时结束写入一条 TIMER 来源通知，dedupe_key 稳定可复算")
    void writesOneTimerNotification() {
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class))).thenReturn(1);

        assertTrue(adapter.notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700));

        ArgumentCaptor<WsNotification> captor = ArgumentCaptor.forClass(WsNotification.class);
        verify(notificationMapper, times(1)).insert(captor.capture());
        WsNotification row = captor.getValue();
        assertEquals(OWNER, row.getOwnerId());
        assertEquals("TIMER", row.getSourceType(), "来源类型必须是 schema 允许的 TIMER");
        assertEquals(TIMER, row.getSourceId());
        assertEquals("timer:tmr_45min:COMPLETED", row.getDedupeKey());
        assertEquals("计时结束", row.getTitle());
        assertEquals(Boolean.FALSE, row.getIsRead());
        assertTrue(row.getNotificationId().startsWith("ntf_"));
        assertTrue(row.getSummary().contains("45 分钟"));
        assertTrue(row.getSummary().contains("倒计时"));
    }

    @Test
    @DisplayName("同一计时器重复触发：去重命中，不写第二条")
    void duplicateTriggerDoesNotInsertSecondRow() {
        when(notificationMapper.selectCount(any())).thenReturn(1L);

        assertFalse(adapter.notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700));
        assertFalse(adapter.notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700));
        verify(notificationMapper, never()).insert(any(WsNotification.class));
    }

    @Test
    @DisplayName("并发下唯一键冲突：吞掉 DuplicateKeyException 且返回 false（仍是 1 条）")
    void concurrentDuplicateKeyIsSwallowed() {
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class)))
                .thenThrow(new DuplicateKeyException("uk_ws_notification_owner_dedupe"));

        assertFalse(adapter.notifyTimerCompleted(OWNER, TIMER, "COUNTDOWN", 2700));
    }

    @Test
    @DisplayName("番茄钟模式的摘要用“番茄钟”措辞，短计时用秒")
    void summaryReflectsModeAndShortDuration() {
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class))).thenReturn(1);

        adapter.notifyTimerCompleted(OWNER, "tmr_pomo", "POMODORO", 90);

        ArgumentCaptor<WsNotification> captor = ArgumentCaptor.forClass(WsNotification.class);
        verify(notificationMapper).insert(captor.capture());
        assertTrue(captor.getValue().getSummary().contains("番茄钟"));
        assertTrue(captor.getValue().getSummary().contains("90 秒"));
    }

    @Test
    @DisplayName("参数缺失时不写库（防御脏调用）")
    void blankIdentifiersAreIgnored() {
        assertFalse(adapter.notifyTimerCompleted(null, TIMER, "COUNTDOWN", 2700));
        assertFalse(adapter.notifyTimerCompleted(OWNER, " ", "COUNTDOWN", 2700));
        verify(notificationMapper, never()).insert(any(WsNotification.class));
    }
}
