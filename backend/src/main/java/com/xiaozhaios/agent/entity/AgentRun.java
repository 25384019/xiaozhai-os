package com.xiaozhaios.agent.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Agent 执行主表（agent_run）。与 task_run 一对一（唯一键 task_run_id）。
 */
@Data
@TableName(value = "agent_run", autoResultMap = true)
public class AgentRun {

    @TableId(value = "agent_run_id", type = IdType.INPUT)
    private String agentRunId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("task_run_id")
    private String taskRunId;

    @TableField("goal_text")
    private String goalText;

    /** 允许访问的资源范围 + 模型覆盖信息（kbIds / fileIds / providerId / model）。 */
    @TableField(value = "allowed_scope_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> allowedScope;

    /** PENDING | PLANNING | RUNNING | WAITING_APPROVAL | WAITING_CLARIFICATION | PAUSED |
     *  SUCCEEDED | PARTIAL | FAILED | CANCELLED */
    @TableField("status")
    private String status;

    @TableField("current_plan_version")
    private Integer currentPlanVersion;

    @TableField("budget_max_steps")
    private Integer budgetMaxSteps;

    @TableField("budget_max_model_calls")
    private Integer budgetMaxModelCalls;

    @TableField("budget_timeout_sec")
    private Integer budgetTimeoutSec;

    @TableField("used_steps")
    private Integer usedSteps;

    @TableField("used_model_calls")
    private Integer usedModelCalls;

    @TableField("started_at")
    private LocalDateTime startedAt;

    @TableField("finished_at")
    private LocalDateTime finishedAt;

    @TableField(value = "terminal_reason", updateStrategy = FieldStrategy.ALWAYS)
    private String terminalReason;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
