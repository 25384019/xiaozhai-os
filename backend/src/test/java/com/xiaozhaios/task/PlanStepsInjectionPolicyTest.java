package com.xiaozhaios.task;

import com.xiaozhaios.task.service.PlanStepsInjectionPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * planSteps 注入通道准入策略单测（SECURITY-REVIEW M-5）。
 *
 * <p>要求：只有非生产 profile 且显式开关打开才可用；生产 profile 无论开关如何都拒绝。</p>
 */
class PlanStepsInjectionPolicyTest {

    @Test
    void productionProfileAlwaysRejects() {
        assertFalse(PlanStepsInjectionPolicy.isAllowed(true, true),
                "生产 profile 下即使显式开关打开也必须拒绝");
        assertFalse(PlanStepsInjectionPolicy.isAllowed(true, false));
    }

    @Test
    void nonProductionRequiresExplicitSwitch() {
        assertFalse(PlanStepsInjectionPolicy.isAllowed(false, false),
                "开关默认关闭，测试通道不得默认暴露");
        assertTrue(PlanStepsInjectionPolicy.isAllowed(false, true));
    }
}
