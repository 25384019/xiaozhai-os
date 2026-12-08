package com.xiaozhaios.file.controller;

import com.xiaozhaios.file.dto.FileDtos;
import com.xiaozhaios.file.entity.FileObject;
import com.xiaozhaios.file.service.FileService;
import com.xiaozhaios.file.service.RangeFileSender;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;

/**
 * 文件接口：上传 / 列表（含配额） / 逻辑删除 / 支持 Range 的下载。
 */
@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final FileService fileService;
    private final FilePort filePort;
    private final com.xiaozhaios.file.service.IdempotencyService idempotencyService;

    public FileController(FileService fileService,
                          FilePort filePort,
                          com.xiaozhaios.file.service.IdempotencyService idempotencyService) {
        this.fileService = fileService;
        this.filePort = filePort;
        this.idempotencyService = idempotencyService;
    }

    @GetMapping
    public FileDtos.FileListResponse list(
            @RequestParam(required = false) String workspaceId,
            @RequestParam(required = false) String folderId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return fileService.list(workspaceId, folderId, cursor, limit);
    }

    /**
     * workspaceId 允许缺省：缺省时按 owner 自动解析/懒创建默认工作区（前端首次上传即可用）。
     *
     * <p>缺陷修复（P0 补全阶段，AC-FILE-004）：接入 {@code Idempotency-Key}。
     * 此前该请求头被完全忽略——同一个 key 连续提交两次会**产生两个文件**（已实测复现）。
     * 现在同一 owner + 同一 key + 同一内容：
     * <ul>
     *   <li>首次 → 正常执行并记 COMPLETED；</li>
     *   <li>再次 → 409 {@code IDEMPOTENCY_CONFLICT}，不会重复落库（唯一键
     *       {@code uk(owner_id, scope, idempotency_key)} 保证并发下也只有一个赢家）；</li>
     *   <li>同 key 不同内容 → 409（客户端用法错误）。</li>
     * </ul>
     * 不传该头则完全保持原行为（不做幂等），向后兼容。
     */
    @PostMapping("/upload")
    @ResponseStatus(HttpStatus.CREATED)
    public FileDtos.FileObjectView upload(
            @RequestParam(value = "workspaceId", required = false) String workspaceId,
            @RequestParam(value = "folderId", required = false) String folderId,
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey)
            throws IOException {
        String ownerId = CurrentUserContext.requireUserId();
        // 幂等指纹 = 文件内容摘要 + 目标参数，保证"同 key 同内容"才视为重复请求。
        // 安全修复（M-7）：摘要改为流式读取，避免 readAllBytes 把最大 50MB 的文件全量读进堆内存
        // （并发上传时可直接打爆堆）。分块大小 8KB，内存占用与文件大小无关。
        byte[] payload = (String.valueOf(workspaceId) + '|' + String.valueOf(folderId) + '|'
                + file.getOriginalFilename() + '|' + file.getSize() + '|')
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] contentDigest = streamingSha256(file);
        byte[] combined = new byte[payload.length + contentDigest.length];
        System.arraycopy(payload, 0, combined, 0, payload.length);
        System.arraycopy(contentDigest, 0, combined, payload.length, contentDigest.length);
        return idempotencyService.execute(ownerId, "file.upload", idempotencyKey, combined,
                () -> fileService.upload(file, workspaceId, folderId));
    }

    /**
     * 流式计算文件 SHA-256（不缓存整文件内容）。
     * 配额（50MB）仍由 {@code FileService.upload} 与 multipart 配置把关，这里只读不落盘。
     */
    private byte[] streamingSha256(MultipartFile file) throws IOException {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            try (var in = file.getInputStream()) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return digest.digest();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    @DeleteMapping("/{fileId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String fileId) {
        fileService.delete(fileId);
    }

    @GetMapping("/{fileId}/content")
    public void content(@PathVariable String fileId,
                        HttpServletRequest request,
                        HttpServletResponse response) throws IOException {
        String ownerId = CurrentUserContext.requireUserId();
        // 先做归属与 ACTIVE 校验（越权统一 404 隐身），再走 Range 流式输出
        Path path = filePort.resolveAuthorizedFilePath(ownerId, fileId);
        FileObject object = fileService.requireOwnedFile(fileId, ownerId);
        String contentType = object.getDetectedMimeType() != null
                ? object.getDetectedMimeType() : object.getMimeType();
        long length = object.getSizeBytes() == null ? java.nio.file.Files.size(path) : object.getSizeBytes();
        // 安全修复（SECURITY-REVIEW M-1）：只有白名单内的安全类型（位图 / PDF / 音频）允许 inline 回放，
        // HTML / SVG / 未知类型一律强制 attachment，防止同源存储型 XSS。
        boolean inline = com.xiaozhaios.file.service.MimeSniffer.isSafeInline(contentType);
        String disposition = inline ? "inline" : "attachment";
        // Header 只放 ASCII：中文文件名走 RFC 5987 的 filename* 参数，避免容器拒绝非 ISO-8859-1 头
        response.setHeader("Content-Disposition",
                disposition + "; filename=\"download\"; filename*=UTF-8''"
                        + java.net.URLEncoder.encode(sanitizeHeader(object.getDisplayName()),
                        java.nio.charset.StandardCharsets.UTF_8));
        // 纵深防御：即使浏览器收到奇怪的 Content-Type 也不做内容嗅探
        response.setHeader("X-Content-Type-Options", "nosniff");
        RangeFileSender.send(request, response, path, contentType, length);
    }

    private String sanitizeHeader(String name) {
        if (name == null) {
            return "download";
        }
        return name.replace("\"", "").replace("\r", "").replace("\n", "");
    }
}
