package com.xiaozhaios.core.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 跨路由持久化音乐播放队列状态 music_queue_state（唯一键 owner + device_id） */
@Data
@TableName(value = "music_queue_state", autoResultMap = true)
public class MusicQueueState {

    @TableId
    private String queueId;
    private String ownerId;
    private String deviceId;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> trackIdsJson;

    private Integer currentIndex;
    private BigDecimal positionSec;
    private String playMode;
    private BigDecimal volume;
    private Long version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
