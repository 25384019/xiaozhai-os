package com.xiaozhaios.core.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 持久化番茄钟 / 倒计时 prod_timer_session */
@Data
@TableName("prod_timer_session")
public class ProdTimerSession {

    @TableId
    private String timerId;
    private String ownerId;
    private String mode;
    private Integer durationSec;
    private LocalDateTime startedAtUtc;
    private LocalDateTime endAtUtc;
    private String status;
    private LocalDateTime notifiedAt;
    private Integer remainingSec;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
