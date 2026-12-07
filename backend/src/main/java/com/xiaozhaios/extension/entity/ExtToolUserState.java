package com.xiaozhaios.extension.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户级工具启停状态（ext_tool_user_state）。唯一键 owner_id + tool_key + tool_version。
 */
@Data
@TableName(value = "ext_tool_user_state", autoResultMap = true)
public class ExtToolUserState {

    @TableId(value = "state_id", type = IdType.INPUT)
    private String stateId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("tool_key")
    private String toolKey;

    @TableField("tool_version")
    private String toolVersion;

    @TableField("enabled")
    private Boolean enabled;

    @TableField("version")
    private Long version;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
