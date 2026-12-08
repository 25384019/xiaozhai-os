package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库标签表 kb_tag（按 owner 隔离，name 唯一）。 */
@Data
@TableName("kb_tag")
public class KbTag {

    @TableId
    private String tagId;
    private String ownerId;
    private String name;
    private LocalDateTime createdAt;
}
