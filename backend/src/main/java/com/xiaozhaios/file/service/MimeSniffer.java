package com.xiaozhaios.file.service;

import java.util.Locale;
import java.util.Set;

/**
 * 文件魔数 MIME 检测（P0 不引入 Tika，只覆盖常见类型）。
 *
 * <p>安全修复（SECURITY-REVIEW M-1）：检测链路<b>不再回退到客户端声明的 Content-Type</b>。
 * 此前 {@code detect(head, name, declared)} 在魔数与扩展名都识别不出时会直接采信客户端声明，
 * 攻击者上传 HTML/SVG 时只要声明 {@code text/html} 就能让下载接口以内联方式回放，形成存储型 XSS。
 * 现在无法识别即返回 {@code application/octet-stream}（下载时强制 attachment）。</p>
 */
public final class MimeSniffer {

    /**
     * 允许浏览器内联展示的 MIME 白名单。
     *
     * <p>只包含不会执行脚本的类型：位图 / PDF / 音频。
     * 刻意排除 {@code text/html}、{@code image/svg+xml}、{@code text/xml} 等可承载脚本的类型。</p>
     */
    private static final Set<String> SAFE_INLINE_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/gif",
            "image/webp",
            "application/pdf",
            "audio/mpeg",
            "audio/wav",
            "audio/ogg",
            "audio/mp4",
            "audio/flac",
            "audio/webm"
    );

    private MimeSniffer() {
    }

    /**
     * 兼容旧调用：客户端声明的 {@code declaredMime} 参数已被<b>忽略</b>，仅为源码兼容保留。
     *
     * @deprecated 使用 {@link #detect(byte[], String)}；客户端声明的 MIME 不可信。
     */
    @Deprecated
    public static String detect(byte[] head, String fileName, String declaredMime) {
        return detect(head, fileName);
    }

    /**
     * 仅依据服务端可见的信息（魔数 → 文件名扩展名）推断 MIME。
     * 识别不出时返回 {@code application/octet-stream}，绝不采信客户端声明。
     */
    public static String detect(byte[] head, String fileName) {
        String magic = detectByMagic(head);
        if (magic != null) {
            return magic;
        }
        String byExtension = detectByExtension(fileName);
        if (byExtension != null) {
            return byExtension;
        }
        // 关键安全语义：不要回退到客户端声明，识别不了就按二进制处理
        return "application/octet-stream";
    }

    /** 只有白名单内的类型允许以 {@code Content-Disposition: inline} 回放，其余一律 attachment。 */
    public static boolean isSafeInline(String mime) {
        if (mime == null || mime.isBlank()) {
            return false;
        }
        String normalized = mime.trim().toLowerCase(Locale.ROOT);
        // 去掉可能存在的参数（如 text/plain; charset=utf-8）
        int semicolon = normalized.indexOf(';');
        if (semicolon >= 0) {
            normalized = normalized.substring(0, semicolon).trim();
        }
        return SAFE_INLINE_TYPES.contains(normalized);
    }

    private static String detectByMagic(byte[] head) {
        if (head == null || head.length < 4) {
            return null;
        }
        if (startsWith(head, 0x89, 0x50, 0x4E, 0x47)) {
            return "image/png";
        }
        if (startsWith(head, 0xFF, 0xD8, 0xFF)) {
            return "image/jpeg";
        }
        if (startsWith(head, 0x47, 0x49, 0x46, 0x38)) {
            return "image/gif";
        }
        if (startsWith(head, 0x25, 0x50, 0x44, 0x46)) {
            return "application/pdf";
        }
        if (startsWith(head, 0x50, 0x4B, 0x03, 0x04)) {
            return "application/zip";
        }
        if (startsWith(head, 0x49, 0x44, 0x33)) {
            return "audio/mpeg";
        }
        if (startsWith(head, 0xFF, 0xFB) || startsWith(head, 0xFF, 0xF3) || startsWith(head, 0xFF, 0xF2)) {
            return "audio/mpeg";
        }
        if (startsWith(head, 0x52, 0x49, 0x46, 0x46) && head.length >= 12
                && head[8] == 'W' && head[9] == 'A' && head[10] == 'V' && head[11] == 'E') {
            return "audio/wav";
        }
        if (startsWith(head, 0x4F, 0x67, 0x67, 0x53)) {
            return "audio/ogg";
        }
        if (startsWith(head, 0x66, 0x4C, 0x61, 0x43)) {
            return "audio/flac";
        }
        if (head.length >= 12 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') {
            return "audio/mp4";
        }
        if (startsWith(head, 0x1A, 0x45, 0xDF, 0xA3)) {
            return "audio/webm";
        }
        return null;
    }

    private static String detectByExtension(String fileName) {
        if (fileName == null) {
            return null;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        String ext = lower.substring(dot);
        return switch (ext) {
            case ".md", ".markdown" -> "text/markdown";
            case ".txt", ".log" -> "text/plain";
            case ".json" -> "application/json";
            case ".csv" -> "text/csv";
            case ".html", ".htm" -> "text/html";
            case ".png" -> "image/png";
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".gif" -> "image/gif";
            case ".webp" -> "image/webp";
            case ".pdf" -> "application/pdf";
            case ".mp3" -> "audio/mpeg";
            case ".wav" -> "audio/wav";
            case ".m4a" -> "audio/mp4";
            case ".ogg", ".oga" -> "audio/ogg";
            case ".flac" -> "audio/flac";
            default -> null;
        };
    }

    private static boolean startsWith(byte[] data, int... signature) {
        if (data.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((data[i] & 0xFF) != (signature[i] & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    public static boolean isAudio(String mime) {
        return mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/");
    }
}
