package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库不可变修订 kb_revision */
@Data
@TableName("kb_revision")
public class KbRevision {

    @TableId
    private String revisionId;
    private String ownerId;
    private String docId;
    private Integer revisionNo;
    private String contentMarkdown;
    private String contentHash;
    private String sourceType;
    private Long indexGeneration;
    private String indexStatus;
    private LocalDateTime createdAt;
}
