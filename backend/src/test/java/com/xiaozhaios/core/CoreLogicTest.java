package com.xiaozhaios.core;

import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.file.service.MimeSniffer;
import com.xiaozhaios.kb.service.MarkdownChunker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Worker-Core 纯逻辑单测：不启动 Spring 上下文、不连 MySQL，可在离线环境运行。
 */
class CoreLogicTest {

    @Test
    void markdownChunkerKeepsExactOffsets() {
        String markdown = """
                # 一级标题

                这是第一段正文，用于验证分片偏移能够精确回定位。

                ## 二级标题

                第二段正文内容。

                ```
                # 代码块里的井号不是标题
                ```
                """;
        List<MarkdownChunker.Chunk> chunks = MarkdownChunker.split(markdown);
        assertFalse(chunks.isEmpty(), "至少应切出一个分片");
        for (MarkdownChunker.Chunk chunk : chunks) {
            assertTrue(chunk.charStart() >= 0);
            assertTrue(chunk.charStart() < chunk.charEnd());
            // 偏移必须能精确回到原文
            assertEquals(chunk.text(), markdown.substring(chunk.charStart(), chunk.charEnd()).strip());
        }
        assertTrue(chunks.stream().anyMatch(c -> c.headingPath() != null && c.headingPath().contains("一级标题")));
        assertTrue(chunks.stream().anyMatch(c -> c.headingPath() != null && c.headingPath().contains("二级标题")));
    }

    @Test
    void markdownChunkerSplitsLongDocument() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 120; i++) {
            builder.append("第").append(i).append("行：这是一段用于验证长文档会被切成多个分片的正文内容。\n\n");
        }
        List<MarkdownChunker.Chunk> chunks = MarkdownChunker.split(builder.toString());
        assertTrue(chunks.size() > 1, "长文档应切分为多个分片");
        for (int i = 0; i < chunks.size(); i++) {
            assertEquals(i, chunks.get(i).index());
        }
    }

    @Test
    void mimeSnifferDetectsMagicBytes() {
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        assertEquals("image/png", MimeSniffer.detect(png, "a.bin", null));

        byte[] mp3 = {'I', 'D', '3', 0x03, 0x00};
        assertEquals("audio/mpeg", MimeSniffer.detect(mp3, "a.bin", null));

        assertEquals("text/markdown", MimeSniffer.detect(new byte[]{'#', ' ', 'x'}, "note.md", null));
        assertTrue(MimeSniffer.isAudio("audio/mpeg"));
        assertFalse(MimeSniffer.isAudio("image/png"));
    }

    @Test
    void pagingProducesCursorContract() {
        List<Integer> all = List.of(1, 2, 3, 4, 5);
        PageResponse<Integer> first = Paging.slice(all, null, 2);
        assertEquals(List.of(1, 2), first.items());
        assertTrue(first.hasMore());
        assertEquals("2", first.nextCursor());
        assertEquals(5L, first.total());

        PageResponse<Integer> second = Paging.slice(all, first.nextCursor(), 2);
        assertEquals(List.of(3, 4), second.items());
        assertEquals("4", second.nextCursor());

        PageResponse<Integer> last = Paging.slice(all, second.nextCursor(), 2);
        assertEquals(List.of(5), last.items());
        assertFalse(last.hasMore());
        assertEquals(null, last.nextCursor());
    }

    @Test
    void workspaceCatalogContainsP0Apps() {
        assertNotNull(com.xiaozhaios.core.service.WorkspaceCatalog.find("kb").orElse(null));
        assertNotNull(com.xiaozhaios.core.service.WorkspaceCatalog.find("music").orElse(null));
        assertTrue(com.xiaozhaios.core.service.WorkspaceCatalog.allKeys().contains("timer"));
    }
}
