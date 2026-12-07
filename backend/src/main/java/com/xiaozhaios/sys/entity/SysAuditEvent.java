package com.xiaozhaios.sys.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/** 安全与行为审计日志（只追加）sys_audit_event */
@Data
@TableName(value = "sys_audit_event", autoResultMap = true)
public class SysAuditEvent {

    @TableId
    private String eventId;
    private String ownerId;
    private String traceId;
    private String actorType;
    private String actorId;
    private String module;
    private String action;
    private String targetType;
    private String targetId;
    private String decision;
    private String reasonCode;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> sanitizedMetaJson;

    private String taskRunId;
    private String stepId;
    private LocalDateTime createdAt;
}
