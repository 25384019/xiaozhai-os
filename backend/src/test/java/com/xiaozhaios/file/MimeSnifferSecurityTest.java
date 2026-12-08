package com.xiaozhaios.file;

import com.xiaozhaios.file.service.MimeSniffer;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MIME 检测与内联白名单回归测试（SECURITY-REVIEW M-1）。
 *
 * <p>核心断言：客户端声明的 Content-Type 不再参与检测；HTML/SVG 等可执行类型
 * 不允许 inline 回放。</p>
 */
class MimeSnifferSecurityTest {

    @Test
    void declaredContentTypeIsIgnored() {
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        // 攻击者声明 text/html，但文件名 .bin 且无魔数 → 必须落为二进制，不得采信声明
        assertEquals("application/octet-stream",
                MimeSniffer.detect(html, "payload.bin", "text/html"));
        // 即使文件名带 html 扩展，也由服务端扩展名表决定（下载侧仍会强制 attachment）
        assertEquals("text/html", MimeSniffer.detect(html, "payload.html", "image/png"));
    }

    @Test
    void magicBytesWinOverDeclaredType() {
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        assertEquals("image/png", MimeSniffer.detect(png, "whatever.html", "text/html"));
    }

    @Test
    void onlySafeTypesAreInlineWhitelisted() {
        assertTrue(MimeSniffer.isSafeInline("image/png"));
        assertTrue(MimeSniffer.isSafeInline("image/jpeg"));
        assertTrue(MimeSniffer.isSafeInline("application/pdf"));
        assertTrue(MimeSniffer.isSafeInline("audio/mpeg"));
        assertTrue(MimeSniffer.isSafeInline("IMAGE/PNG"));

        assertFalse(MimeSniffer.isSafeInline("text/html"));
        assertFalse(MimeSniffer.isSafeInline("image/svg+xml"));
        assertFalse(MimeSniffer.isSafeInline("application/xhtml+xml"));
        assertFalse(MimeSniffer.isSafeInline("text/plain"));
        assertFalse(MimeSniffer.isSafeInline(null));
        assertFalse(MimeSniffer.isSafeInline("application/octet-stream"));
    }
}
