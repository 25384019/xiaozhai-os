package com.xiaozhaios.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 对话会话实体，对应表 {@code chat_session}。
 */
@Data
@TableName(value = "chat_session", autoResultMap = true)
public class ChatSession {

    @TableId(value = "session_id", type = IdType.INPUT)
    private String sessionId;

    private String ownerId;

    private String title;

    /** QA | AGENT */
    private String mode;

    private String activeProviderId;

    private String activeModel;

    /** 绑定的知识库 ID 列表（JSON 列，NOT NULL，空集合写 []） */
    @TableField(value = "bound_kb_ids_json", typeHandler = JacksonTypeHandler.class)
    private List<String> boundKbIds;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
