package com.xiaozhaios.memory.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 长期记忆引用审计记录，对应表 {@code mem_usage_log}（只追加）。
 * purpose: PROMPT_INJECTION | AGENT_CONTEXT | REVOCATION。
 */
@Data
@TableName("mem_usage_log")
public class MemUsageLog {

    @TableId(value = "usage_id", type = IdType.INPUT)
    private String usageId;

    private String ownerId;

    private String memoryId;

    private String chatMessageId;

    private String taskRunId;

    private String purpose;

    private LocalDateTime usedAt;

    private LocalDateTime createdAt;
}
