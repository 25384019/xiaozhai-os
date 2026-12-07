package com.xiaozhaios.task;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.mapper.AgentRunMapper;
import com.xiaozhaios.core.entity.WsNotification;
import com.xiaozhaios.core.mapper.WsNotificationMapper;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskNotificationService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 任务通知服务单测（AC-TASK-007）：去重 / 补投 / 挂起态不推进送达标记。
 *
 * <p>这些用例只用 Mockito 隔离 Mapper，验证的是服务层判定与写入语义；
 * 真实 SQL（唯一键去重、条件更新、崩溃后补投）由
 * {@code com.xiaozhaios.task.TaskReliabilityIntegrationTest} 在隔离库上验证。</p>
 */
@ExtendWith(MockitoExtension.class)
class TaskNotificationServiceTest {

    @Mock
    private TaskRunMapper taskRunMapper;
    @Mock
    private WsNotificationMapper notificationMapper;
    @Mock
    private AgentRunMapper agentRunMapper;

    private TaskNotificationService service;

    /**
     * 纯单测没有 MyBatis-Plus 的 Mapper 扫描过程，Lambda 条件构造器需要手动注册实体元数据，
     * 否则 {@code WsNotification::getIsRead} 这类 lambda 会抛 "can not find lambda cache"。
     */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, WsNotification.class);
        TableInfoHelper.initTableInfo(assistant, TaskRun.class);
        TableInfoHelper.initTableInfo(assistant, AgentRun.class);
    }

    @BeforeEach
    void setUp() {
        service = new TaskNotificationService(taskRunMapper, notificationMapper, agentRunMapper);
    }

    // ------------------------------------------------------------------ 基础判定

    @Test
    void eventKeyCoversTerminalAndWaitingStates() {
        assertEquals("SUCCEEDED", TaskNotificationService.eventKeyOf(run("SUCCEEDED", null)));
        assertEquals("PARTIAL", TaskNotificationService.eventKeyOf(run("PARTIAL", null)));
        assertEquals("FAILED", TaskNotificationService.eventKeyOf(run("FAILED", null)));
        assertEquals("CANCELLED", TaskNotificationService.eventKeyOf(run("CANCELLED", null)));
        assertEquals("PENDING_RECONCILE", TaskNotificationService.eventKeyOf(run("PENDING_RECONCILE", "RECOVERING")));
        assertEquals("WAITING_APPROVAL", TaskNotificationService.eventKeyOf(run("RUNNING", "WAITING_APPROVAL")));
        assertEquals("WAITING_CLARIFICATION", TaskNotificationService.eventKeyOf(run("RUNNING", "WAITING_CLARIFICATION")));

        // 用户自己按暂停 / 正常执行中 / 无状态，一律不打扰
        assertNull(TaskNotificationService.eventKeyOf(run("RUNNING", "PAUSED")));
        assertNull(TaskNotificationService.eventKeyOf(run("RUNNING", null)));
        assertNull(TaskNotificationService.eventKeyOf(run("QUEUED", null)));
        assertNull(TaskNotificationService.eventKeyOf(new TaskRun()));
    }

    @Test
    void dedupeKeyIsTaskRunIdPlusEventKey() {
        assertEquals("task:tsk_abc:SUCCEEDED", TaskNotificationService.dedupeKeyOf("tsk_abc", "SUCCEEDED"));
        assertEquals("task:tsk_abc:WAITING_APPROVAL",
                TaskNotificationService.dedupeKeyOf("tsk_abc", "WAITING_APPROVAL"));
        assertEquals("SUCCEEDED", TaskNotificationService.eventKeyFromDedupe("task:tsk_abc:SUCCEEDED"));
        assertNull(TaskNotificationService.eventKeyFromDedupe(null));
    }

    // ------------------------------------------------------------------ 去重

    @Test
    void terminalRunWritesOneNotificationAndMarksDelivered() {
        TaskRun run = run("SUCCEEDED", null);
        run.setOwnerId("usr_alice");
        run.setArtifacts(List.of(java.util.Map.of("docId", "doc_1")));

        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class))).thenReturn(1);
        when(agentRunMapper.selectOne(any())).thenReturn(agentRun("帮我写一篇笔记"));
        when(taskRunMapper.markNotificationDelivered(anyString(), any(LocalDateTime.class))).thenReturn(1);

        assertTrue(service.deliver(run));

        ArgumentCaptor<WsNotification> captor = ArgumentCaptor.forClass(WsNotification.class);
        verify(notificationMapper, times(1)).insert(captor.capture());
        WsNotification row = captor.getValue();
        assertEquals("usr_alice", row.getOwnerId());
        assertEquals("TASK", row.getSourceType());
        assertEquals("tsk_1", row.getSourceId());
        assertEquals("task:tsk_1:SUCCEEDED", row.getDedupeKey());
        assertEquals("任务执行成功", row.getTitle());
        assertTrue(row.getSummary().contains("帮我写一篇笔记"));
        assertTrue(row.getSummary().contains("产物 1 项"));
        assertEquals(Boolean.FALSE, row.getIsRead());
        assertTrue(row.getNotificationId().startsWith("ntf_"));

        verify(taskRunMapper, times(1)).markNotificationDelivered(anyString(), any(LocalDateTime.class));
    }

    @Test
    void secondDeliveryForSameEventDoesNotWriteTwice() {
        TaskRun run = run("SUCCEEDED", null);
        run.setOwnerId("usr_alice");

        // 第二次扫描：通知已存在（唯一键去重生效后 selectCount = 1）
        when(notificationMapper.selectCount(any())).thenReturn(1L);
        when(taskRunMapper.markNotificationDelivered(anyString(), any(LocalDateTime.class))).thenReturn(1);

        assertFalse(service.deliver(run));
        verify(notificationMapper, never()).insert(any(WsNotification.class));
        // 即使通知已存在，终态标记仍要收敛，避免永久反复扫描
        verify(taskRunMapper, times(1)).markNotificationDelivered(anyString(), any(LocalDateTime.class));
    }

    @Test
    void duplicateKeyOnInsertIsSwallowedAndStillMarksDelivered() {
        TaskRun run = run("FAILED", null);
        run.setOwnerId("usr_alice");
        run.setErrorCode("INTERNAL_ERROR");

        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class)))
                .thenThrow(new DuplicateKeyException("uk_ws_notification_owner_dedupe"));
        when(agentRunMapper.selectOne(any())).thenReturn(agentRun("写笔记"));
        when(taskRunMapper.markNotificationDelivered(anyString(), any(LocalDateTime.class))).thenReturn(1);

        // 并发下另一个节点刚写入了同一事件：只允许一条，且不抛异常
        assertFalse(service.deliver(run));
        verify(taskRunMapper, times(1)).markNotificationDelivered(anyString(), any(LocalDateTime.class));
    }

    // ------------------------------------------------------------------ 补投

    @Test
    void failedDeliveryIsRetriedNextRoundAndDoesNotMarkDelivered() {
        TaskRun terminal = run("SUCCEEDED", null);
        terminal.setOwnerId("usr_alice");

        when(taskRunMapper.selectTerminalUndelivered(any(Integer.class))).thenReturn(List.of(terminal));
        when(taskRunMapper.selectWaitingAttention(any(Integer.class))).thenReturn(List.of());
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class)))
                .thenThrow(new RuntimeException("notification table unavailable"));
        when(agentRunMapper.selectOne(any())).thenReturn(agentRun("目标"));

        // 投递失败不能把 delivered_at 推进，否则就永久丢通知了
        assertEquals(0, service.sweep(20));
        verify(taskRunMapper, never()).markNotificationDelivered(anyString(), any(LocalDateTime.class));
    }

    @Test
    void sweepDeliversTerminalAndWaitingAndCountsOnlyNewOnes() {
        TaskRun terminal = run("SUCCEEDED", null);
        terminal.setOwnerId("usr_alice");
        TaskRun waiting = run("RUNNING", "WAITING_APPROVAL");
        waiting.setTaskRunId("tsk_2");
        waiting.setOwnerId("usr_alice");

        when(taskRunMapper.selectTerminalUndelivered(any(Integer.class))).thenReturn(List.of(terminal));
        when(taskRunMapper.selectWaitingAttention(any(Integer.class))).thenReturn(List.of(waiting));
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class))).thenReturn(1);
        when(agentRunMapper.selectOne(any())).thenReturn(agentRun("目标"));
        when(taskRunMapper.markNotificationDelivered(anyString(), any(LocalDateTime.class))).thenReturn(1);

        assertEquals(2, service.sweep(20));
        verify(notificationMapper, times(2)).insert(any(WsNotification.class));
        // 只有终态推进 notification_delivered_at；挂起态不能推进，否则终态通知会丢
        verify(taskRunMapper, times(1)).markNotificationDelivered(anyString(), any(LocalDateTime.class));
    }

    @Test
    void waitingClarificationIsNotifiedButNotMarkedDelivered() {
        TaskRun waiting = run("RUNNING", "WAITING_CLARIFICATION");
        waiting.setOwnerId("usr_bob");

        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(notificationMapper.insert(any(WsNotification.class))).thenReturn(1);
        when(agentRunMapper.selectOne(any())).thenReturn(agentRun("写笔记"));

        assertTrue(service.deliver(waiting));
        ArgumentCaptor<WsNotification> captor = ArgumentCaptor.forClass(WsNotification.class);
        verify(notificationMapper).insert(captor.capture());
        assertEquals("task:tsk_1:WAITING_CLARIFICATION", captor.getValue().getDedupeKey());
        assertEquals("任务等待补充授权或目标", captor.getValue().getTitle());
        verify(taskRunMapper, never()).markNotificationDelivered(anyString(), any(LocalDateTime.class));
    }

    @Test
    void pausedTaskProducesNoNotification() {
        TaskRun paused = run("RUNNING", "PAUSED");
        paused.setOwnerId("usr_alice");
        assertFalse(service.deliver(paused));
        verify(notificationMapper, never()).insert(any(WsNotification.class));
    }

    // ------------------------------------------------------------------ 已读

    @Test
    void markAllReadReturnsUpdatedRows() {
        when(notificationMapper.update(any(), any())).thenReturn(3);
        assertEquals(3, service.markAllRead("usr_alice"));
    }

    // ------------------------------------------------------------------ helpers

    private static TaskRun run(String status, String subStatus) {
        TaskRun run = new TaskRun();
        run.setTaskRunId("tsk_1");
        run.setOwnerId("usr_alice");
        run.setStatus(status);
        run.setSubStatus(subStatus);
        run.setLeaseVersion(0L);
        run.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        run.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return run;
    }

    private static AgentRun agentRun(String goal) {
        AgentRun agentRun = new AgentRun();
        agentRun.setAgentRunId("agr_1");
        agentRun.setTaskRunId("tsk_1");
        agentRun.setGoalText(goal);
        return agentRun;
    }
}
