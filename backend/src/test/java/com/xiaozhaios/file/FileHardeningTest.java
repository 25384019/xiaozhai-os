package com.xiaozhaios.file;

import com.xiaozhaios.file.controller.FileController;
import com.xiaozhaios.file.entity.FileObject;
import com.xiaozhaios.file.service.FileService;
import com.xiaozhaios.file.service.IdempotencyService;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.security.CurrentUser;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 下载回放与上传摘要回归测试（SECURITY-REVIEW M-1 / M-7）。
 */
@ExtendWith(MockitoExtension.class)
class FileHardeningTest {

    @Mock
    private FileService fileService;
    @Mock
    private FilePort filePort;
    @Mock
    private IdempotencyService idempotencyService;

    @TempDir
    Path tempDir;

    @AfterEach
    void clearContext() {
        CurrentUserContext.clear();
    }

    private FileController controller() {
        return new FileController(fileService, filePort, idempotencyService);
    }

    private void authenticate() {
        CurrentUserContext.set(new CurrentUser("usr_1", "alice", "USER", "ses_1", "Asia/Shanghai"));
    }

    @Test
    void htmlDownloadIsForcedToAttachmentWithNosniff() throws Exception {
        authenticate();
        Path file = tempDir.resolve("x.html");
        Files.writeString(file, "<script>alert(1)</script>");
        FileObject object = ownedFile("x.html", "text/html", Files.size(file));
        when(filePort.resolveAuthorizedFilePath("usr_1", "fil_1")).thenReturn(file);
        when(fileService.requireOwnedFile("fil_1", "usr_1")).thenReturn(object);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/files/fil_1/content");
        MockHttpServletResponse response = new MockHttpServletResponse();
        controller().content("fil_1", request, response);

        String disposition = response.getHeader("Content-Disposition");
        assertTrue(disposition.startsWith("attachment;"), "HTML 必须强制下载而非内联回放，实际=" + disposition);
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    }

    @Test
    void pngDownloadMayStayInline() throws Exception {
        authenticate();
        Path file = tempDir.resolve("a.png");
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        Files.write(file, png);
        FileObject object = ownedFile("a.png", "image/png", png.length);
        when(filePort.resolveAuthorizedFilePath("usr_1", "fil_1")).thenReturn(file);
        when(fileService.requireOwnedFile("fil_1", "usr_1")).thenReturn(object);

        MockHttpServletResponse response = new MockHttpServletResponse();
        controller().content("fil_1", new MockHttpServletRequest("GET", "/x"), response);

        assertTrue(response.getHeader("Content-Disposition").startsWith("inline;"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    }

    @Test
    void uploadedContentDigestIsComputedStreaming() throws Exception {
        authenticate();
        // 4MB 内容：旧实现 readAllBytes() 会整块进堆；新实现按 8KB 分块 update，结果必须一致
        byte[] content = new byte[4 * 1024 * 1024];
        for (int i = 0; i < content.length; i++) {
            content[i] = (byte) (i * 31);
        }
        org.springframework.mock.web.MockMultipartFile file =
                new org.springframework.mock.web.MockMultipartFile("file", "big.bin",
                        "application/octet-stream", content);

        doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(4)).get())
                .when(idempotencyService)
                .execute(anyString(), anyString(), any(), any(byte[].class), any());
        when(fileService.upload(any(), any(), any())).thenReturn(null);

        controller().upload(null, null, file, "key-1");

        ArgumentCaptor<byte[]> payloadCaptor = ArgumentCaptor.forClass(byte[].class);
        verify(idempotencyService).execute(eq("usr_1"), eq("file.upload"), eq("key-1"),
                payloadCaptor.capture(), any());

        byte[] combined = payloadCaptor.getValue();
        byte[] digest = Arrays.copyOfRange(combined, combined.length - 32, combined.length);
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(content), digest,
                "流式摘要必须与整文件摘要一致");
        verify(fileService).upload(eq(file), eq(null), eq(null));
    }

    private FileObject ownedFile(String name, String mime, long size) {
        FileObject object = new FileObject();
        object.setFileId("fil_1");
        object.setOwnerId("usr_1");
        object.setDisplayName(name);
        object.setMimeType(mime);
        object.setDetectedMimeType(mime);
        object.setSizeBytes(size);
        object.setStatus("ACTIVE");
        return object;
    }
}
