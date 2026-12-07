package com.xiaozhaios.agent.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.agent.entity.ToolInvocationAttempt;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 工具调用尝试 Mapper。
 *
 * <p>注意：{@code selectLatest} 不能写成 {@code @Select("SELECT * ...")} 注解 SQL，
 * 因为注解 SQL 不走 BaseMapper 的 autoResultMap，会让
 * {@code sanitized_args_json} / {@code receipt_body_json} 的 JSON 反序列化失效。
 * 这里改为 {@code selectOne} 走 BaseMapper。</p>
 */
public interface ToolInvocationAttemptMapper extends BaseMapper<ToolInvocationAttempt> {

    @Select("SELECT COALESCE(MAX(attempt_no), 0) FROM tool_invocation_attempt WHERE step_id = #{stepId}")
    Integer selectMaxAttemptNo(@Param("stepId") String stepId);

    /**
     * 统计某个 Agent 执行实例实际发起过的工具调用次数（跨全部计划版本）。
     *
     * <p>用于 AC-AGENT-004 的「无限循环防护：总调用上限兜底」——以真实派发回执为准，
     * 比步骤数更贴近实际消耗。{@code tool_invocation_attempt} 没有 agent_run_id 列，
     * 因此通过 {@code agent_step} 关联。</p>
     */
    @Select("SELECT COUNT(*) FROM tool_invocation_attempt a "
            + "JOIN agent_step s ON s.step_id = a.step_id "
            + "WHERE s.agent_run_id = #{agentRunId}")
    long countByAgentRunId(@Param("agentRunId") String agentRunId);

    /** 取某步骤最新一次尝试（走 BaseMapper，JSON 列可正确反序列化）。 */
    default ToolInvocationAttempt selectLatest(@Param("stepId") String stepId) {
        return selectOne(new LambdaQueryWrapper<ToolInvocationAttempt>()
                .eq(ToolInvocationAttempt::getStepId, stepId)
                .orderByDesc(ToolInvocationAttempt::getAttemptNo)
                .last("LIMIT 1"));
    }
}