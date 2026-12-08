package com.xiaozhaios.task.service;

import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.TaskRunPort;
import com.xiaozhaios.task.dto.CreateAgentTaskRequest;
import com.xiaozhaios.task.dto.TaskRunView;
import org.springframework.stereotype.Component;

/**
 * {@link TaskRunPort} 的 task 模块实现：把会话侧的执行请求翻译成真实的
 * {@link TaskRunService#createAgentTask} 调用（AC-CHAT-004）。
 *
 * <p>这里刻意不复制任何落库 SQL：{@code task_run} / {@code agent_run} 由
 * {@link TaskRunService} 按生产路径写入（含 source_type 枚举校验、预算夹取、
 * planSteps 注入闸门、事件与审计），因此不会出现「为通过验收而伪造任务行」。</p>
 */
@Component
public class ChatTaskRunAdapter implements TaskRunPort {

    /** 会话内执行请求的来源类型（schema 枚举 CHAT_AGENT | MANUAL | IMPORT）。 */
    private static final String SOURCE_TYPE_CHAT_AGENT = "CHAT_AGENT";

    private final TaskRunService taskRunService;

    public ChatTaskRunAdapter(TaskRunService taskRunService) {
        this.taskRunService = taskRunService;
    }

    @Override
    public String createChatAgentTask(CreateChatAgentTaskCommand command) {
        if (command == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "任务创建上下文不能为空");
        }
        if (command.ownerId() == null || command.ownerId().isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        CreateAgentTaskRequest request = new CreateAgentTaskRequest(
                command.goal(),
                SOURCE_TYPE_CHAT_AGENT,
                command.kbIds(),
                command.fileIds(),
                command.grantIds(),
                command.providerId(),
                command.model(),
                command.maxSteps(),
                command.maxModelCalls(),
                command.timeoutSec(),
                // 费用 / 工具调用兜底 / 循环阈值 / planSteps 均不由会话入口透传：
                // 会话是面向用户的生产入口，不开放测试注入通道与费用参数。
                null,
                null,
                null,
                null,
                null);
        TaskRunView view = taskRunService.createAgentTask(command.ownerId(), request);
        return view.taskRunId();
    }
}
