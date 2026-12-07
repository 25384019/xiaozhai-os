package com.xiaozhaios.file.service;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;

/**
 * HTTP Range 流式输出工具：支持 bytes=start-end，返回 206 + Content-Range；越界返回 416。
 * 文件下载与音乐流共用，避免一次性读全量到内存。
 */
public final class RangeFileSender {

    private static final int BUFFER_SIZE = 64 * 1024;

    private RangeFileSender() {
    }

    public static void send(HttpServletRequest request,
                            HttpServletResponse response,
                            Path path,
                            String contentType,
                            long totalLength) throws IOException {
        response.setHeader("Accept-Ranges", "bytes");
        response.setContentType(contentType == null || contentType.isBlank()
                ? "application/octet-stream" : contentType);
        response.setHeader("X-Content-Type-Options", "nosniff");

        if (totalLength <= 0) {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentLengthLong(0);
            return;
        }

        long start = 0L;
        long end = totalLength - 1;
        boolean partial = false;

        String rangeHeader = request.getHeader("Range");
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            String spec = rangeHeader.substring("bytes=".length()).trim();
            // 只取第一段，多段 Range 按单段处理（前端播放器场景足够）
            int comma = spec.indexOf(',');
            if (comma > 0) {
                spec = spec.substring(0, comma).trim();
            }
            int dash = spec.indexOf('-');
            if (dash < 0) {
                response.setStatus(416);
                response.setHeader("Content-Range", "bytes */" + totalLength);
                return;
            }
            try {
                String startPart = spec.substring(0, dash).trim();
                String endPart = spec.substring(dash + 1).trim();
                if (startPart.isEmpty()) {
                    // bytes=-N 表示最后 N 字节
                    long suffix = Long.parseLong(endPart);
                    start = Math.max(0, totalLength - suffix);
                    end = totalLength - 1;
                } else {
                    start = Long.parseLong(startPart);
                    end = endPart.isEmpty() ? totalLength - 1 : Long.parseLong(endPart);
                }
            } catch (NumberFormatException ex) {
                response.setStatus(416);
                response.setHeader("Content-Range", "bytes */" + totalLength);
                return;
            }
            if (start < 0 || start >= totalLength || end < start) {
                response.setStatus(416);
                response.setHeader("Content-Range", "bytes */" + totalLength);
                return;
            }
            if (end >= totalLength) {
                end = totalLength - 1;
            }
            partial = true;
        }

        long contentLength = end - start + 1;
        if (partial) {
            response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
            response.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + totalLength);
        } else {
            response.setStatus(HttpServletResponse.SC_OK);
        }
        response.setContentLengthLong(contentLength);

        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            file.seek(start);
            byte[] buffer = new byte[BUFFER_SIZE];
            long remaining = contentLength;
            var output = response.getOutputStream();
            while (remaining > 0) {
                int read = file.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) {
                    break;
                }
                output.write(buffer, 0, read);
                remaining -= read;
            }
            output.flush();
        }
    }
}
