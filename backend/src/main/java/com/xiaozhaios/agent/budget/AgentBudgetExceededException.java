package com.xiaozhaios.agent.budget;

/**
 * 预算超限异常：由 {@code AgentPlanner} 在「剩余步骤预算为 0、拒绝再次规划」等前置场景抛出，
 * 由 {@code AgentRuntimeService} 捕获后走统一的预算终止路径（不继续派发）。
 *
 * <p><b>注意（AC-AGENT-004 根因修复后）</b>：规划器不再因「模型返回的步骤数超过剩余步数预算」
 * 抛此异常——那种情况改为把完整计划落库，由运行时在派发前逐条判定：超预算的剩余步骤置
 * {@code SKIPPED}、写 {@code task.budget_exceeded} 事件、任务收口为预算超限终态。</p>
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
