package com.xiaozhaios.core.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 工作台最近打开应用表 ws_recent_app（唯一键 owner + app_key） */
@Data
@TableName("ws_recent_app")
public class WsRecentApp {

    @TableId
    private String recentId;
    private String ownerId;
    private String appKey;
    private String targetRefId;
    private LocalDateTime lastOpenedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
