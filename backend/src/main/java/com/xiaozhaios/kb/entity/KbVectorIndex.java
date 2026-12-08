package com.xiaozhaios.kb.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 向量索引状态表 kb_vector_index：记录每个修订的向量索引状态、模型版本与一致性信息。
 *
 * <p>与 MySQL ngram 的 {@code kb_revision.index_status} 相互独立：
 * 前者管理关键词全文索引，本表管理可选语义向量索引，互不覆盖。
 */
@Data
@TableName("kb_vector_index")
public class KbVectorIndex {

    @TableId
    private String indexId;
    private String ownerId;
    private String kbId;
    private String docId;
    private String revisionId;
    private Integer revisionNo;
    /** PENDING | INDEXED | FAILED | SKIPPED | DELETED */
    private String vectorState;
    private String modelVersion;
    private Integer dimension;
    private Integer pointCount;
    private Integer retryCount;
    private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
