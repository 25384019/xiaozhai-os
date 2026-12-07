package com.xiaozhaios.kb.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown 分片器：按标题分节 + 目标长度合并，保留原文 char_start / char_end 与标题路径，
 * 供 kb_chunk 全文检索后精确回定位到原文。
 */
public final class MarkdownChunker {

    /** 单分片目标字符数（ngram 检索召回与此均衡） */
    private static final int TARGET_CHUNK_CHARS = 600;

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");

    public record Chunk(int index, String headingPath, int charStart, int charEnd, String text) {
    }

    private MarkdownChunker() {
    }

    public static List<Chunk> split(String markdown) {
        List<Chunk> chunks = new ArrayList<>();
        if (markdown == null || markdown.isBlank()) {
            return chunks;
        }
        String[] lines = markdown.split("\n", -1);
        Deque<String> headingStack = new ArrayDeque<>();
        List<int[]> levelStack = new ArrayList<>();

        StringBuilder buffer = new StringBuilder();
        int bufferStart = -1;
        int cursor = 0;
        boolean inFence = false;
        int index = 0;

        for (String line : lines) {
            int lineStart = cursor;
            int lineEnd = cursor + line.length();
            cursor = lineEnd + 1; // 计入换行符

            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inFence = !inFence;
            }

            Matcher heading = inFence ? null : HEADING.matcher(line);
            if (heading != null && heading.matches()) {
                // 标题前的内容先落盘
                index = flush(chunks, buffer, bufferStart, lineStart, headingPath(headingStack), index);
                buffer.setLength(0);
                bufferStart = -1;

                int level = heading.group(1).length();
                String text = heading.group(2).trim();
                while (!levelStack.isEmpty() && levelStack.get(levelStack.size() - 1)[0] >= level) {
                    levelStack.remove(levelStack.size() - 1);
                    headingStack.pollLast();
                }
                levelStack.add(new int[]{level});
                headingStack.addLast(text);
                // 缺陷修复（P0 集成验证 R6，低危但影响检索正确性）：
                // 原实现遇到标题行就 `continue`，标题文本永不进入分片缓冲。后果：
                // ① 纯标题文档（如只有一个 `# 压测 6`）切出 0 个分片，却被标成
                //    index_status='INDEXED'——状态谎称已索引、实际永远搜不到；
                // ② 用标题里的词检索不到该文档。
                // 修复：标题行同样进入缓冲，参与分片与全文索引。
                if (bufferStart < 0) {
                    bufferStart = lineStart;
                }
                buffer.append(line).append('\n');
                continue;
            }

            if (bufferStart < 0) {
                bufferStart = lineStart;
            }
            buffer.append(line).append('\n');

            if (buffer.length() >= TARGET_CHUNK_CHARS && !inFence) {
                index = flush(chunks, buffer, bufferStart, cursor, headingPath(headingStack), index);
                buffer.setLength(0);
                bufferStart = -1;
            }
        }
        flush(chunks, buffer, bufferStart, markdown.length(), headingPath(headingStack), index);
        return chunks;
    }

    private static int flush(List<Chunk> chunks, StringBuilder buffer, int start, int end,
                             String headingPath, int index) {
        String text = buffer.toString();
        if (text.isBlank()) {
            return index;
        }
        String trimmed = text.strip();
        // 分片忽略尾部纯空白，但字符偏移仍覆盖原始区间
        int offsetAdjust = text.indexOf(trimmed);
        int actualStart = start + Math.max(offsetAdjust, 0);
        int actualEnd = Math.min(end, actualStart + trimmed.length());
        chunks.add(new Chunk(index, headingPath, actualStart, actualEnd, trimmed));
        return index + 1;
    }

    private static String headingPath(Deque<String> headingStack) {
        if (headingStack.isEmpty()) {
            return null;
        }
        return String.join(" > ", headingStack);
    }
}
