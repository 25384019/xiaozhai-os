package com.xiaozhaios.kb;

import com.xiaozhaios.kb.service.WikiLinkParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 双向链接解析单测（真实正文语法，非随机数据）。 */
class WikiLinkParserTest {

    @Test
    void extractsUniqueTargetsInOrder() {
        String md = "见 [[北斗七星]] 与 [[大熊座]]，又见 [[北斗七星]]。显式引用 [[doc:doc_abc123]]。";
        List<String> targets = WikiLinkParser.extract(md);
        assertEquals(List.of("北斗七星", "大熊座", "doc:doc_abc123"), targets);
    }

    @Test
    void emptyWhenNoLinks() {
        assertTrue(WikiLinkParser.extract("没有任何链接的普通文本").isEmpty());
        assertTrue(WikiLinkParser.extract(null).isEmpty());
        assertTrue(WikiLinkParser.extract("").isEmpty());
    }

    @Test
    void explicitDocRefHelpers() {
        assertTrue(WikiLinkParser.isExplicitDocRef("doc:x"));
        assertFalse(WikiLinkParser.isExplicitDocRef("标题"));
        assertEquals("doc_abc", WikiLinkParser.docRefId("doc:doc_abc"));
        assertEquals("标题", WikiLinkParser.docRefId("标题"));
    }

    @Test
    void ignoresEmptyBracketsAndMultiline() {
        assertTrue(WikiLinkParser.extract("[[]]").isEmpty());
        assertTrue(WikiLinkParser.extract("[[含\n换行]]").isEmpty());
    }
}
