package com.xiaozhaios.memory.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 个人长期记忆实体，对应表 {@code mem_entry}。
 *
 * <p>状态机：CANDIDATE | CONFIRMED | REJECTED | CONFLICT_PENDING | EXPIRED | REVOKED | SUPERSEDED。
 * 只有 CONFIRMED 状态会被注入提示词；REVOKED 立即从检索中剔除。
 */
@Data
@TableName("mem_entry")
public class MemEntry {

    @TableId(value = "memory_id", type = IdType.INPUT)
    private String memoryId;

    private String ownerId;

    /** PREFERENCE | GOAL | PROJECT | FACT | HEALTH | FINANCE */
    private String category;

    private String topicKey;

    private String scope;

    private String contentText;

    /** USER_EXPLICIT | MODEL_INFERRED | UNCONFIRMED_GUESS */
    private String statementType;

    private String status;

    private Boolean isSensitive;

    private Boolean allowExternalSend;

    private BigDecimal confidence;

    private Integer importance;

    private LocalDateTime validFrom;

    private LocalDateTime validTo;

    /** CHAT | MANUAL | TASK */
    private String sourceType;

    private String sourceRefId;

    private String replacedByMemoryId;

    private Long version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
