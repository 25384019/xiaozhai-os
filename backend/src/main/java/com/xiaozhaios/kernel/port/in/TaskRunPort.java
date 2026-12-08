package com.xiaozhaios.kernel.port.in;

import java.util.List;

/**
 * 会话 → 后台任务的端口（AC-CHAT-004）。
 *
 * <p>背景：{@code chat} 模块此前在 AGENT 模式下只返回流地址，不创建 {@code task_run}，
 * 验收标准「同一句修改指令在普通问答（QA）不写数据、在执行模式（AGENT）有任务记录」
 * 的后半句因此无法满足。为了不让 {@code chat} 直接依赖 {@code task} 模块（避免模块化单体
 * 内出现 chat → task 的编译期耦合与潜在循环依赖），这里在 kernel 只声明端口，
 * 由 {@code task} 模块提供实现并在运行时注入。</p>
 *
 * <p>实现方必须走真实的 {@code TaskRunService.createAgentTask} 路径：
 * 真实写 {@code task_run} + {@code agent_run}，不得伪造任务行；任务之后仍由
 * {@code TaskLeaseScheduler} 经 DB 租约抢占后交给 {@code AgentRuntimeService} 执行，
 * 授权校验、审批、状态机语义均不会被本端口绕过。</p>
 */
public interface TaskRunPort {

    /**
     * 为会话内的一次执行请求创建真实后台任务（含 Agent 执行实例）。
     *
     * @return 新建的 {@code task_run_id}（{@code tsk_} 前缀）
     */
    String createChatAgentTask(CreateChatAgentTaskCommand command);

    /**
     * 创建会话任务所需的上下文。
     *
     * @param ownerId       归属用户（由认证上下文获得，绝不信任请求体）
     * @param sessionId     来源会话 ID（{@code task_run} 当前没有会话列，仅用于日志/排障）
     * @param goal          任务目标（会话里用户输入的那句指令）
     * @param kbIds         本轮绑定的知识库
     * @param fileIds       本轮绑定的文件
     * @param grantIds      用户显式指定的授权 ID（可为空，由授权闸门在每一步复核）
     * @param providerId    选定的模型供应商 ID（可为空）
     * @param model         选定的模型名（可为空）
     * @param maxSteps      步骤预算（可为空，落库时夹取到安全范围）
     * @param maxModelCalls 模型调用预算（可为空）
     * @param timeoutSec    超时预算秒数（可为空）
     */
    record CreateChatAgentTaskCommand(
            String ownerId,
            String sessionId,
            String goal,
            List<String> kbIds,
            List<String> fileIds,
            List<String> grantIds,
            String providerId,
            String model,
            Integer maxSteps,
            Integer maxModelCalls,
            Integer timeoutSec
    ) {
    }
}
