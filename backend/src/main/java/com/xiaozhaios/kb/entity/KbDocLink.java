package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档双向链接表 kb_doc_link。
 *
 * <p>基于真实正文中的 {@code [[目标标题]]} / {@code [[doc:目标ID]]} 语法解析生成，
 * 双向表示：A→B 存在链接时同时落 A→B 与 B→A 两条边（{@code bidirectional=1}）。
 */
@Data
@TableName("kb_doc_link")
public class KbDocLink {

    @TableId
    private String linkId;
    private String ownerId;
    private String kbId;
    private String sourceDocId;
    private String targetDocId;
    /** 目标标题（用于展示，目标暂未创建时也可保留） */
    private String targetTitle;
    private Boolean bidirectional;
    private LocalDateTime createdAt;
}
