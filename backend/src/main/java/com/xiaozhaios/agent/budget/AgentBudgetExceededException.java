package com.xiaozhaios.agent.budget;

/**
 * 预算超限异常：由 {@code AgentPlanner} 在「模型返回的步骤数超过剩余步数预算」时抛出，
 * 由 {@code AgentRuntimeService} 捕获后走统一的预算终止路径（不继续派发）。
 *
 * <p>故意不使用 {@code kernel.ErrorCode}：P0 的 ErrorCode 是「对外 API 错误码」，
 * 而预算耗尽属于任务内部终止原因（terminal_reason），不应该变成 HTTP 错误。
 * 因此这里只携带原因码字符串。</p>
 */
public class AgentBudgetExceededException extends RuntimeException {

    private final String reasonCode;

    public AgentBudgetExceededException(String reasonCode, String message) {
        super(message);
        this.reasonCode = reasonCode;
    }

    public String getReasonCode() {
        return reasonCode;
    }
}
