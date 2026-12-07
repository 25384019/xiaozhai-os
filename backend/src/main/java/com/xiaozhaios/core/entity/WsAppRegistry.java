package com.xiaozhaios.core.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 工作台用户应用启停表 ws_app_registry */
@Data
@TableName("ws_app_registry")
public class WsAppRegistry {

    @TableId
    private String registryId;
    private String ownerId;
    private String appKey;
    private Boolean userEnabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
