package com.xiaozhaios.file.service;

/**
 * 文件魔数 MIME 检测（P0 不引入 Tika，只覆盖常见类型）。
 */
public final class MimeSniffer {

    private MimeSniffer() {
    }

    public static String detect(byte[] head, String fileName, String declaredMime) {
        String magic = detectByMagic(head);
        if (magic != null) {
            return magic;
        }
        String byExtension = detectByExtension(fileName);
        if (byExtension != null) {
            return byExtension;
        }
        if (declaredMime != null && !declaredMime.isBlank()) {
            return declaredMime;
        }
        return "application/octet-stream";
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
        String lower = fileName.toLowerCase();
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
        return mime != null && mime.toLowerCase().startsWith("audio/");
    }
}
