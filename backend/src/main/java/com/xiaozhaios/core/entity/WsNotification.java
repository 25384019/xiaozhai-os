package com.xiaozhaios.core.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 工作台通知中心表 ws_notification（唯一键 owner + dedupe_key） */
@Data
@TableName("ws_notification")
public class WsNotification {

    @TableId
    private String notificationId;
    private String ownerId;
    private String dedupeKey;
    private String sourceType;
    private String sourceId;
    private String title;
    private String summary;
    private Boolean isRead;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
