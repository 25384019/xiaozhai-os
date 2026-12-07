package com.xiaozhaios.core.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 个人音乐曲库 music_track */
@Data
@TableName("music_track")
public class MusicTrack {

    @TableId
    private String trackId;
    private String ownerId;
    private String fileId;
    private String title;
    private String artist;
    private String album;
    private String coverFileId;
    private BigDecimal durationSec;
    private String mimeType;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
