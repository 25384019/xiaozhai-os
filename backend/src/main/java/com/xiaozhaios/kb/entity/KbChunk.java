package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库全文检索分片 kb_chunk（MySQL ngram） */
@Data
@TableName("kb_chunk")
public class KbChunk {

    @TableId
    private String chunkId;
    private String ownerId;
    private String docId;
    private String revisionId;
    private Integer chunkIndex;
    private String headingPath;
    private Integer charStart;
    private Integer charEnd;
    private String chunkText;
    private LocalDateTime createdAt;
}
