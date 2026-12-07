package com.xiaozhaios.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Agent 计划快照（agent_plan）。同一 agent_run 的 plan_version 从 1 递增，只追加不覆盖。
 */
@Data
@TableName(value = "agent_plan", autoResultMap = true)
public class AgentPlan {

    @TableId(value = "plan_id", type = IdType.INPUT)
    private String planId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("agent_run_id")
    private String agentRunId;

    @TableField("plan_version")
    private Integer planVersion;

    /** 步骤清单：[{stepNo, toolKey, toolVersion, args:{...}, summary}] */
    @TableField(value = "steps_json", typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> steps;

    @TableField("change_reason")
    private String changeReason;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
