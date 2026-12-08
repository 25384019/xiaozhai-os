package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 文档-标签关联表 kb_doc_tag（文档与标签多对多）。 */
@Data
@TableName("kb_doc_tag")
public class KbDocTag {

    @TableId
    private String id;
    private String ownerId;
    private String docId;
    private String tagId;
    private LocalDateTime createdAt;
}
