package com.xiaozhaios.chat;

import com.xiaozhaios.chat.dto.ChatMessageView;
import com.xiaozhaios.chat.dto.ChatSendRequest;
import com.xiaozhaios.chat.dto.ChatSendResponse;
import com.xiaozhaios.chat.entity.ChatMessage;
import com.xiaozhaios.chat.entity.ChatSession;
import com.xiaozhaios.chat.mapper.ChatMessageMapper;
import com.xiaozhaios.chat.mapper.ChatSessionMapper;
import com.xiaozhaios.chat.service.ChatGenerationService;
import com.xiaozhaios.chat.service.ChatService;
import com.xiaozhaios.chat.service.ChatSessionService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.KbPort;
import com.xiaozhaios.kernel.port.in.TaskRunPort;
import com.xiaozhaios.memory.service.MemoryService;
import com.xiaozhaios.provider.entity.AiProviderConfig;
import com.xiaozhaios.provider.service.ProviderService;
import com.xiaozhaios.provider.spi.AiModelClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AC-CHAT-004 单测：会话内 AGENT 模式必须经 kernel 端口创建真实 task_run，
 * QA 模式不触碰任务端口（零任务数据写入）。
 *
 * <p>这里的端口是 Mockito 替身，验证的是「调用契约与消息回填」；
 * 「确实写了真实 task_run 行、可被 /tasks/runs/{id} 查到」由
 * {@code ChatAgentTaskIntegrationTest} 在独立 schema 上验证。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatServiceAgentTaskTest {

    private static final String OWNER = "usr_chatfix";
    private static final String SESSION = "chs_chatfix";

    @Mock
    private ChatSessionService sessionService;
    @Mock
    private ChatGenerationService generationService;
    @Mock
    private ProviderService providerService;
    @Mock
    private MemoryService memoryService;
    @Mock
    private ChatMessageMapper messageMapper;
    @Mock
    private ChatSessionMapper sessionMapper;
    @Mock
    private ObjectProvider<KbPort> kbPortProvider;
    @Mock
    private ObjectProvider<TaskRunPort> taskRunPortProvider;
    @Mock
    private TaskRunPort taskRunPort;
    @Mock
    private AiModelClient modelClient;

    private ChatService chatService;

    @BeforeEach
    void setUp() {
        chatService = new ChatService(sessionService, generationService, providerService,
                memoryService, messageMapper, sessionMapper, kbPortProvider, taskRunPortProvider);
        when(sessionService.requireOwned(OWNER, SESSION)).thenReturn(session("AGENT"));
        when(providerService.resolve(eq(OWNER), isNull())).thenReturn(resolved());
        when(memoryService.composePromptContext(anyString(), anyString(), anyString(), any(Boolean.class), anyInt()))
                .thenReturn(new MemoryService.PromptMemoryContext(List.of(), List.of()));
        when(kbPortProvider.getIfAvailable()).thenReturn(null);
    }

    // ------------------------------------------------------------------ AGENT

    @Test
    @DisplayName("AGENT 模式：经 TaskRunPort 创建真实任务，taskRunId 回填响应与助手消息")
    void agentModeCreatesTaskAndBackfillsIds() {
        when(taskRunPortProvider.getIfAvailable()).thenReturn(taskRunPort);
        when(taskRunPort.createChatAgentTask(any())).thenReturn("tsk_chatfix_1");

        ChatSendResponse response = chatService.sendMessage(OWNER, SESSION,
                request("把《周报》标题改成 2026 年第 49 周", "AGENT"));

        assertEquals("tsk_chatfix_1", response.taskRunId(), "响应必须带真实 taskRunId");
        assertEquals("/api/v1/chat/streams/" + response.messageId(), response.streamUrl());

        ArgumentCaptor<TaskRunPort.CreateChatAgentTaskCommand> commandCaptor =
                ArgumentCaptor.forClass(TaskRunPort.CreateChatAgentTaskCommand.class);
        verify(taskRunPort, times(1)).createChatAgentTask(commandCaptor.capture());
        TaskRunPort.CreateChatAgentTaskCommand command = commandCaptor.getValue();
        assertEquals(OWNER, command.ownerId());
        assertEquals(SESSION, command.sessionId());
        assertEquals("把《周报》标题改成 2026 年第 49 周", command.goal());
        assertEquals("prv_chatfix", command.providerId(), "任务必须使用会话选定的供应商");
        assertEquals("mock-xiaozhai-v1", command.model());

        ChatMessage assistant = insertedMessages().stream()
                .filter(m -> "ASSISTANT".equals(m.getRole()))
                .findFirst().orElseThrow();
        assertEquals("tsk_chatfix_1", assistant.getLinkedTaskRunId(),
                "助手消息必须回填 linked_task_run_id");
        assertEquals("tsk_chatfix_1", assistant.getModelSnapshot().get("taskRunId"));
        // 事件流照常启动，任务执行由 task/agent 模块接管
        verify(generationService, times(1)).start(any());
    }

    @Test
    @DisplayName("AGENT 模式的助手消息快照可读出 taskRunId")
    void agentMessageViewExposesTaskRunId() {
        ChatMessage stored = new ChatMessage();
        stored.setMessageId("msg_1");
        stored.setRole("ASSISTANT");
        stored.setContentText("计划如下");
        stored.setStatus("COMPLETED");
        stored.setLinkedTaskRunId("tsk_chatfix_1");
        stored.setLastSeq(3L);
        when(messageMapper.selectOne(any())).thenReturn(stored);

        ChatMessageView view = chatService.getMessage(OWNER, "msg_1");
        assertEquals("tsk_chatfix_1", view.taskRunId());
    }

    @Test
    @DisplayName("AGENT 模式：端口缺失时快速失败，且不写任何对话行（不伪造 taskRunId）")
    void agentModeFailsFastWhenPortMissing() {
        when(taskRunPortProvider.getIfAvailable()).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> chatService.sendMessage(OWNER, SESSION, request("改标题", "AGENT")));
        assertEquals(ErrorCode.INTERNAL_ERROR, ex.getErrorCode());
        verify(messageMapper, never()).insert(any(ChatMessage.class));
        verify(generationService, never()).start(any());
    }

    @Test
    @DisplayName("AGENT 模式：任务创建抛领域异常时原样上抛（不吞成 200）")
    void agentModePropagatesDomainError() {
        when(taskRunPortProvider.getIfAvailable()).thenReturn(taskRunPort);
        when(taskRunPort.createChatAgentTask(any()))
                .thenThrow(new BizException(ErrorCode.FORBIDDEN, "planSteps 注入通道不可用"));

        BizException ex = assertThrows(BizException.class,
                () -> chatService.sendMessage(OWNER, SESSION, request("改标题", "AGENT")));
        assertEquals(ErrorCode.FORBIDDEN, ex.getErrorCode());
        verify(messageMapper, never()).insert(any(ChatMessage.class));
    }

    // ------------------------------------------------------------------ QA

    @Test
    @DisplayName("QA 模式：不经过任务端口，taskRunId 为 null（零任务数据写入）")
    void qaModeNeverTouchesTaskPort() {
        when(sessionService.requireOwned(OWNER, SESSION)).thenReturn(session("QA"));

        ChatSendResponse response = chatService.sendMessage(OWNER, SESSION,
                request("这段代码是做什么的？", "QA"));

        assertNull(response.taskRunId());
        verify(taskRunPortProvider, never()).getIfAvailable();
        verify(taskRunPort, never()).createChatAgentTask(any());
        // 只写对话自身的两条消息（USER + ASSISTANT），没有任何任务侧写入
        List<ChatMessage> inserted = insertedMessages();
        assertEquals(2, inserted.size());
        assertTrue(inserted.stream().allMatch(m -> m.getLinkedTaskRunId() == null));
    }

    // ------------------------------------------------------------------ helpers

    private List<ChatMessage> insertedMessages() {
        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, atLeast(0)).insert(captor.capture());
        return new ArrayList<>(captor.getAllValues());
    }

    private ChatSendRequest request(String content, String mode) {
        return new ChatSendRequest(content, mode, null, null, null, null, null, null, null, null);
    }

    private ChatSession session(String mode) {
        ChatSession session = new ChatSession();
        session.setSessionId(SESSION);
        session.setOwnerId(OWNER);
        session.setTitle("新对话");
        session.setMode(mode);
        session.setBoundKbIds(List.of());
        session.setActiveModel("mock-xiaozhai-v1");
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        return session;
    }

    private ProviderService.ResolvedProvider resolved() {
        AiProviderConfig config = new AiProviderConfig();
        config.setProviderId("prv_chatfix");
        config.setOwnerId(OWNER);
        config.setName("Deterministic Mock");
        config.setDefaultModel("mock-xiaozhai-v1");
        config.setIsMock(true);
        config.setBaseUrl(ProviderService.MOCK_BASE_URL);
        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                "prv_chatfix", "Deterministic Mock", ProviderService.MOCK_BASE_URL,
                null, "mock-xiaozhai-v1", true);
        return new ProviderService.ResolvedProvider(config, modelClient, endpoint);
    }
}
