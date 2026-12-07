package com.xiaozhaios.extension.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 全局工具定义（ext_tool_definition，P0 只读，任何用户级开关都写到 ext_tool_user_state）。
 */
@Data
@TableName(value = "ext_tool_definition", autoResultMap = true)
public class ExtToolDefinition {

    @TableId(value = "tool_id", type = IdType.INPUT)
    private String toolId;

    @TableField("tool_key")
    private String toolKey;

    @TableField("tool_version")
    private String toolVersion;

    @TableField("owner_app_key")
    private String ownerAppKey;

    @TableField("source_type")
    private String sourceType;

    @TableField("risk_level")
    private String riskLevel;

    @TableField(value = "input_schema_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> inputSchema;

    @TableField(value = "output_schema_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> outputSchema;

    @TableField("idempotent_mode")
    private String idempotentMode;

    @TableField("rate_limit_per_min")
    private Integer rateLimitPerMin;

    @TableField("status")
    private String status;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
