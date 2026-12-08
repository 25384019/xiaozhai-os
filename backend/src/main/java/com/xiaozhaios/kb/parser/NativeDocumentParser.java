package com.xiaozhaios.kb.parser;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * TXT / MD / HTML 的原生解析实现（零新增依赖）。
 *
 * <ul>
 *   <li>TXT：按 UTF-8 解码后直接作为正文（保留原始换行，段落交给切片器处理）；</li>
 *   <li>MD：原样保留 Markdown（后续由 {@code MarkdownChunker} 按标题切片）；</li>
 *   <li>HTML：用正则剥离 {@code script/style} 与标签，反转义常见实体，得到可检索纯文本，
 *       标题标签额外转成 Markdown 标题以便保留标题路径。</li>
 * </ul>
 */
@Component
public class NativeDocumentParser implements DocumentParser {

    private static final Map<String, String> ENTITIES = Map.of(
            "&amp;", "&", "&lt;", "<", "&gt;", ">", "&quot;", "\"",
            "&#39;", "'", "&apos;", "'", "&nbsp;", " ", "&mdash;", "—", "&ndash;", "–");

    @Override
    public boolean supports(DocumentFormat format) {
        return format == DocumentFormat.TXT || format == DocumentFormat.MD || format == DocumentFormat.HTML;
    }

    @Override
    public ParseResult parse(byte[] content, DocumentFormat format) {
        if (content == null) {
            return ParseResult.ok(format, "");
        }
        try {
            return switch (format) {
                case TXT -> ParseResult.ok(format, new String(content, StandardCharsets.UTF_8));
                case MD -> ParseResult.ok(format, new String(content, StandardCharsets.UTF_8));
                case HTML -> ParseResult.ok(format, htmlToMarkdown(new String(content, StandardCharsets.UTF_8)));
                default -> ParseResult.unsupported(format, "原生解析器不支持格式: " + format);
            };
        } catch (RuntimeException ex) {
            return ParseResult.failed(format, "解析失败: " + ex.getMessage());
        }
    }

    /** HTML → 近似 Markdown 纯文本，零依赖（正则实现，足够检索/预览用途）。 */
    static String htmlToMarkdown(String html) {
        String text = html;
        // 移除脚本、样式、注释
        text = text.replaceAll("(?is)<script\\b[^>]*>.*?</script>", " ");
        text = text.replaceAll("(?is)<style\\b[^>]*>.*?</style>", " ");
        text = text.replaceAll("(?is)<!--.*?-->", " ");
        // 标题 -> Markdown 标题
        for (int level = 1; level <= 6; level++) {
            final int lv = level;
            text = text.replaceAll("(?is)<h" + lv + "\\b[^>]*>(.*?)</h" + lv + ">",
                    "\n" + "#".repeat(lv) + " $1\n");
        }
        // 段落/换行/列表 -> 换行
        text = text.replaceAll("(?is)<(br|/p|/div|/li|/tr|/h[1-6])\\b[^>]*>", "\n");
        text = text.replaceAll("(?is)<li\\b[^>]*>", "\n- ");
        // 剩余标签全部剥离
        text = text.replaceAll("(?is)<[^>]+>", " ");
        // 实体反转义
        for (Map.Entry<String, String> e : ENTITIES.entrySet()) {
            text = text.replace(e.getKey(), e.getValue());
        }
        text = text.replaceAll("&#(\\d+);", " "); // 数字实体兜底清理
        // 压缩空白：行内多空格 → 单空格；多余空行 → 最多两个换行
        text = text.replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        text = text.replaceAll(" *\\n *", "\n");
        text = text.replaceAll("\\n{3,}", "\n\n");
        return text.strip();
    }
}
