package com.xiaozhaios.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.xiaozhaios.chat.dto.CitationView;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * AI 对话消息实体，对应表 {@code chat_message}。
 * 助手消息在流式生成期间为 {@code STREAMING}，随 {@code last_seq} 增量落盘正文。
 */
@Data
@TableName(value = "chat_message", autoResultMap = true)
public class ChatMessage {

    @TableId(value = "message_id", type = IdType.INPUT)
    private String messageId;

    private String ownerId;

    private String sessionId;

    private String parentMessageId;

    /** USER | ASSISTANT | SYSTEM_SUMMARY */
    private String role;

    private String contentText;

    /** STREAMING | COMPLETED | INTERRUPTED | CANCELLED | FAILED */
    private String status;

    @TableField(value = "model_snapshot_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> modelSnapshot;

    private String linkedTaskRunId;

    @TableField(value = "citations_json", typeHandler = JacksonTypeHandler.class)
    private List<CitationView> citations;

    @TableField(value = "memory_refs_json", typeHandler = JacksonTypeHandler.class)
    private List<String> memoryRefs;

    private String usageRequestId;

    private Long lastSeq;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
