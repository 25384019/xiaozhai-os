package com.xiaozhaios.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 对话 SSE 持久事件实体，对应表 {@code chat_stream_event}（只追加）。
 * {@code seq_id} 为消息内严格递增序号，作为 SSE 的 {@code id} 用于 Last-Event-ID 断线重放。
 */
@Data
@TableName(value = "chat_stream_event", autoResultMap = true)
public class ChatStreamEvent {

    @TableId(value = "event_id", type = IdType.INPUT)
    private String eventId;

    private String ownerId;

    private String messageId;

    private Long seqId;

    /** delta | citation | usage | done | error */
    private String eventType;

    @TableField(value = "payload_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> payload;

    private LocalDateTime createdAt;
}
