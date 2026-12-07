package com.xiaozhaios.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.kb.entity.KbChunk;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 分片检索：必须 join kb_document 强制 ACTIVE 且 current_revision_id = chunk.revision_id，
 * 保证「删文 / 旧修订」即刻不可搜。
 */
public interface KbChunkMapper extends BaseMapper<KbChunk> {

    /** ngram 布尔全文检索 */
    List<KbChunk> searchFulltext(@Param("ownerId") String ownerId,
                                 @Param("kbIds") List<String> kbIds,
                                 @Param("booleanQuery") String booleanQuery,
                                 @Param("limit") int limit);

    /** 全文索引不可用或未命中时的兜底 LIKE 检索 */
    List<KbChunk> searchLike(@Param("ownerId") String ownerId,
                             @Param("kbIds") List<String> kbIds,
                             @Param("keyword") String keyword,
                             @Param("limit") int limit);
}
