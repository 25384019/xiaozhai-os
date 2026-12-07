package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库文档主表 kb_document */
@Data
@TableName("kb_document")
public class KbDocument {

    @TableId
    private String docId;
    private String ownerId;
    private String kbId;
    private String folderId;
    private String title;
    private String sourceFileId;
    private String currentRevisionId;
    private Long version;
    private String status;
    private Boolean isStarred;
    private LocalDateTime deletedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
