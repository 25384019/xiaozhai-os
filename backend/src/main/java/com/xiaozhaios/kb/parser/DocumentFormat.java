package com.xiaozhaios.kb.parser;

import java.util.Locale;

/**
 * 知识库支持的文档格式。
 *
 * <p>{@code nativelyParsed} 表示是否由本工程「零新依赖」原生解析；DOCX / PDF 目前
 * 只有扩展点，解析时明确返回 {@code UNSUPPORTED}，绝不伪造正文。
 */
public enum DocumentFormat {

    TXT(true),
    MD(true),
    HTML(true),
    DOCX(false),
    PDF(false),
    UNKNOWN(false);

    private final boolean nativelyParsed;

    DocumentFormat(boolean nativelyParsed) {
        this.nativelyParsed = nativelyParsed;
    }

    public boolean nativelyParsed() {
        return nativelyParsed;
    }

    /** 按文件名后缀判定格式；无后缀返回 {@link #UNKNOWN}。 */
    public static DocumentFormat fromFileName(String fileName) {
        if (fileName == null) {
            return UNKNOWN;
        }
        String name = fileName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return UNKNOWN;
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "txt", "text", "log" -> TXT;
            case "md", "markdown", "mdown" -> MD;
            case "html", "htm", "xhtml" -> HTML;
            case "docx" -> DOCX;
            case "pdf" -> PDF;
            default -> UNKNOWN;
        };
    }

    /** 按 MIME 类型判定（后缀缺失时兜底）。 */
    public static DocumentFormat fromMimeType(String mimeType) {
        if (mimeType == null) {
            return UNKNOWN;
        }
        String mime = mimeType.toLowerCase(Locale.ROOT).trim();
        if (mime.startsWith("text/plain")) {
            return TXT;
        }
        if (mime.equals("text/markdown") || mime.equals("text/x-markdown")) {
            return MD;
        }
        if (mime.equals("text/html") || mime.equals("application/xhtml+xml")) {
            return HTML;
        }
        if (mime.equals("application/pdf")) {
            return PDF;
        }
        if (mime.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) {
            return DOCX;
        }
        return UNKNOWN;
    }
}
