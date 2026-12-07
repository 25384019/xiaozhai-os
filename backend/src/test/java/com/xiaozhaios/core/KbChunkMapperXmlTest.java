package com.xiaozhaios.core;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验自研 Mapper XML（ngram 全文检索）可被 MyBatis 正确解析，且动态 SQL 片段存在。
 * 纯解析、不连数据库。
 */
class KbChunkMapperXmlTest {

    @Test
    void searchMapperXmlParses() throws Exception {
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        String resource = "mapper/core/CoreKbChunkMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            assertNotNull(input, "找不到 " + resource);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        assertTrue(configuration.hasStatement(
                "com.xiaozhaios.kb.mapper.KbChunkMapper.searchFulltext"));
        assertTrue(configuration.hasStatement(
                "com.xiaozhaios.kb.mapper.KbChunkMapper.searchLike"));
        assertTrue(configuration.getSqlFragments().containsKey(
                "com.xiaozhaios.kb.mapper.KbChunkMapper.activeChunkJoin"));
    }
}
