package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库目录表 kb_folder */
@Data
@TableName("kb_folder")
public class KbFolder {

    @TableId
    private String folderId;
    private String ownerId;
    private String kbId;
    private String parentId;
    private String name;
    private String parentKey;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
