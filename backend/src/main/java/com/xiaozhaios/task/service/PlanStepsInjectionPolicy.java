package com.xiaozhaios.task.service;

/**
 * planSteps 注入通道（测试/演示专用）的准入策略。
 *
 * <p>安全背景（SECURITY-REVIEW M-5）：{@code POST /api/v1/tasks/runs} 支持请求体里的
 * {@code planSteps} 直接指定工具步骤序列，可绕过模型规划直接驱动工具。这是测试通道，
 * 不能在生产环境暴露。</p>
 *
 * <p>策略：只有「显式开关打开」且「当前不是生产 profile」时才允许。两个条件缺一不可，
 * 开关默认关闭（{@code xiaozhai.task.plan-steps-injection-enabled=false}），
 * 生产 profile（prod / production）下即使误开开关也一律拒绝。</p>
 */
public final class PlanStepsInjectionPolicy {

    private PlanStepsInjectionPolicy() {
    }

    /**
     * @param productionProfile 当前是否处于生产 profile
     * @param switchEnabled     显式开关是否打开
     * @return true 表示允许使用 planSteps 注入通道
     */
    public static boolean isAllowed(boolean productionProfile, boolean switchEnabled) {
        return switchEnabled && !productionProfile;
    }
}
