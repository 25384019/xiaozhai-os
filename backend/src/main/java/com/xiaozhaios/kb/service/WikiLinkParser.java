package com.xiaozhaios.kb.service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文档正文双向链接解析器：从 Markdown 中提取 {@code [[Target]]} / {@code [[doc:docId]]} 语法。
 *
 * <p>零依赖，纯解析。返回去重保序的链接目标列表（不含方括号）。
 */
public final class WikiLinkParser {

    private static final Pattern LINK = Pattern.compile("\\[\\[([^\\[\\]\\n]{1,200})]]");

    private WikiLinkParser() {
    }

    /** 提取链接目标（标题或 doc:ID），去重保序。 */
    public static List<String> extract(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        Matcher matcher = LINK.matcher(markdown);
        while (matcher.find()) {
            String target = matcher.group(1).trim();
            if (!target.isEmpty()) {
                out.add(target);
            }
        }
        return List.copyOf(out);
    }

    /** 判断某目标是否显式指定 docId（{@code doc:xxx}）。 */
    public static boolean isExplicitDocRef(String target) {
        return target != null && target.startsWith("doc:");
    }

    /** 取显式 docId 部分；非显式返回原串。 */
    public static String docRefId(String target) {
        return isExplicitDocRef(target) ? target.substring("doc:".length()).trim() : target;
    }
}
