package com.xiaozhaios.kb;

import com.xiaozhaios.kb.parser.DocumentFormat;
import com.xiaozhaios.kb.parser.DocumentParser;
import com.xiaozhaios.kb.parser.DocumentParserRegistry;
import com.xiaozhaios.kb.parser.NativeDocumentParser;
import com.xiaozhaios.kb.parser.UnsupportedDocumentParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DocumentParser 适配层单测：TXT/MD/HTML 原生解析；DOCX/PDF 明确 UNSUPPORTED（不伪解析）。
 */
class DocumentParserTest {

    private final DocumentParserRegistry registry =
            new DocumentParserRegistry(List.of(new NativeDocumentParser(), new UnsupportedDocumentParser()));

    @Test
    void txtParsedAsIs() {
        byte[] content = "第一行\n第二行".getBytes(StandardCharsets.UTF_8);
        DocumentParser.ParseResult result = registry.parse("note.txt", "text/plain", content);
        assertTrue(result.isOk());
        assertEquals(DocumentFormat.TXT, result.format());
        assertEquals("第一行\n第二行", result.markdown());
    }

    @Test
    void markdownKeptVerbatim() {
        byte[] content = "# 标题\n\n正文 [[目标]]".getBytes(StandardCharsets.UTF_8);
        DocumentParser.ParseResult result = registry.parse("a.md", "text/markdown", content);
        assertTrue(result.isOk());
        assertEquals(DocumentFormat.MD, result.format());
        assertTrue(result.markdown().contains("# 标题"));
    }

    @Test
    void htmlStrippedToReadableText() {
        String html = "<html><head><style>.x{color:red}</style></head>"
                + "<body><h1>知识库</h1><p>北斗&nbsp;七星 &amp; 大熊座</p>"
                + "<script>alert(1)</script><ul><li>条目一</li></ul></body></html>";
        DocumentParser.ParseResult result = registry.parse("p.html", "text/html",
                html.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.isOk());
        assertEquals(DocumentFormat.HTML, result.format());
        String text = result.markdown();
        assertTrue(text.contains("知识库"));
        assertTrue(text.contains("北斗"));
        assertTrue(text.contains("&") || text.contains("大熊座"));
        // 脚本与样式必须被剥离
        assertFalse(text.contains("alert(1)"));
        assertFalse(text.contains("color:red"));
        assertFalse(text.contains("<script"));
    }

    @Test
    void docxReturnsUnsupportedNotFakeParse() {
        DocumentParser.ParseResult result = registry.parse("report.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[]{0x50, 0x4B, 0x03, 0x04});
        assertEquals(DocumentParser.ParseStatus.UNSUPPORTED, result.status());
        assertNull(result.markdown(), "UNSUPPORTED 必须返回空正文，绝不能伪解析");
        assertNotNull(result.message());
        assertTrue(result.message().contains("暂不支持"));
    }

    @Test
    void pdfReturnsUnsupported() {
        DocumentParser.ParseResult result = registry.parse("a.pdf", "application/pdf",
                new byte[]{0x25, 0x50, 0x44, 0x46});
        assertEquals(DocumentParser.ParseStatus.UNSUPPORTED, result.status());
        assertNull(result.markdown());
    }

    @Test
    void unknownFormatIsUnsupported() {
        DocumentParser.ParseResult result = registry.parse("a.bin", "application/octet-stream",
                new byte[]{1, 2, 3});
        assertEquals(DocumentParser.ParseStatus.UNSUPPORTED, result.status());
    }

    @Test
    void formatDetectionBySuffixAndMime() {
        assertEquals(DocumentFormat.MD, DocumentFormat.fromFileName("x.MARKDOWN"));
        assertEquals(DocumentFormat.HTML, DocumentFormat.fromFileName("x.htm"));
        assertEquals(DocumentFormat.UNKNOWN, DocumentFormat.fromFileName("noext"));
        assertEquals(DocumentFormat.TXT, DocumentFormat.fromMimeType("text/plain; charset=utf-8"));
        assertTrue(DocumentFormat.HTML.nativelyParsed());
        assertFalse(DocumentFormat.PDF.nativelyParsed());
    }
}
