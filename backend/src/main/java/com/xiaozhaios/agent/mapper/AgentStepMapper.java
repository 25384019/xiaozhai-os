package com.xiaozhaios.agent.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.agent.entity.AgentStep;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Agent 步骤 Mapper。
 *
 * <p>注意：{@code selectByPlan} 之前用 {@code @Select("SELECT * ...")} 注解 SQL 实现，
 * 这种写法<b>不会走 BaseMapper 的 autoResultMap</b>，导致
 * {@code agent_step.args_json} 的 {@code JacksonTypeHandler} 失效——
 * 存进去的入参在执行时被反序列化成空 {@code Map}，工具因此报
 * 「kb.create_note 需要 title/contentMarkdown」。
 * 现改为走 BaseMapper 的 {@code selectList}，确保 JSON 列正确映射。</p>
 */
public interface AgentStepMapper extends BaseMapper<AgentStep> {

    /**
     * 按计划版本查询步骤（走 BaseMapper，JSON 列可正确反序列化）。
     */
    default List<AgentStep> selectByPlan(@Param("agentRunId") String agentRunId,
                                        @Param("planVersion") Integer planVersion) {
        return selectList(new LambdaQueryWrapper<AgentStep>()
                .eq(AgentStep::getAgentRunId, agentRunId)
                .eq(AgentStep::getPlanVersion, planVersion)
                .orderByAsc(AgentStep::getStepNo));
    }
}