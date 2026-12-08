package com.xiaozhaios.file.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.file.dto.FileDtos;
import com.xiaozhaios.file.entity.FileObject;
import com.xiaozhaios.file.entity.FileVersion;
import com.xiaozhaios.file.entity.FileWorkspace;
import com.xiaozhaios.file.mapper.FileObjectMapper;
import com.xiaozhaios.file.mapper.FileVersionMapper;
import com.xiaozhaios.file.mapper.FileWorkspaceMapper;
import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.kernel.web.TraceIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 文件服务：配额校验 → 魔数 MIME 检测 → SHA-256 → 本地落盘 → file_object + file_version。
 */
@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);

    private static final long DEFAULT_QUOTA_BYTES = 1073741824L;

    private final FileObjectMapper fileObjectMapper;
    private final FileVersionMapper fileVersionMapper;
    private final FileWorkspaceMapper workspaceMapper;
    private final XiaoZhaiProperties properties;
    private final AuditPort auditPort;

    public FileService(FileObjectMapper fileObjectMapper,
                       FileVersionMapper fileVersionMapper,
                       FileWorkspaceMapper workspaceMapper,
                       XiaoZhaiProperties properties,
                       AuditPort auditPort) {
        this.fileObjectMapper = fileObjectMapper;
        this.fileVersionMapper = fileVersionMapper;
        this.workspaceMapper = workspaceMapper;
        this.properties = properties;
        this.auditPort = auditPort;
    }

    public static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- 工作区

    /**
     * 按 owner 解析默认工作区；不存在则懒创建（前端首次上传无需知道 workspaceId）。
     */
    @Transactional
    public FileWorkspace ensureDefaultWorkspace(String ownerId) {
        List<FileWorkspace> existing = workspaceMapper.selectList(Wrappers.<FileWorkspace>lambdaQuery()
                .eq(FileWorkspace::getOwnerId, ownerId)
                .orderByAsc(FileWorkspace::getCreatedAt));
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        FileWorkspace workspace = new FileWorkspace();
        workspace.setWorkspaceId(IdGenerator.nextId("fws_"));
        workspace.setOwnerId(ownerId);
        workspace.setName("我的文件空间");
        workspace.setQuotaBytes(DEFAULT_QUOTA_BYTES);
        workspace.setUsedBytes(0L);
        workspaceMapper.insert(workspace);
        return workspace;
    }

    private FileWorkspace requireWorkspace(String ownerId, String workspaceId) {
        if (workspaceId == null || workspaceId.isBlank()) {
            return ensureDefaultWorkspace(ownerId);
        }
        FileWorkspace workspace = workspaceMapper.selectById(workspaceId);
        if (workspace == null || !ownerId.equals(workspace.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return workspace;
    }

    // ---------------------------------------------------------------- 上传

    @Transactional
    public FileDtos.FileObjectView upload(MultipartFile file, String workspaceId, String folderId) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "上传文件不能为空");
        }
        String ownerId = CurrentUserContext.requireUserId();
        FileWorkspace workspace = requireWorkspace(ownerId, workspaceId);

        long declaredSize = file.getSize();
        long maxFileSize = properties.getStorage() == null ? 52428800L : properties.getStorage().getMaxFileSizeBytes();
        if (declaredSize > maxFileSize) {
            throw new BizException(ErrorCode.QUOTA_EXCEEDED,
                    "单个文件超过上限 " + maxFileSize + " 字节");
        }

        String originalName = file.getOriginalFilename() == null ? "unnamed.bin" : file.getOriginalFilename();
        String displayName = sanitizeDisplayName(originalName);
        String fileId = IdGenerator.nextId("fil_");
        String extension = extractExtension(displayName);
        String relativePath = buildRelativePath(ownerId, fileId, extension);
        Path target = resolveStoragePath(relativePath);

        String sha256;
        long written;
        String detectedMime;
        try {
            Files.createDirectories(target.getParent());
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream rawInput = file.getInputStream();
                 DigestInputStream digestInput = new DigestInputStream(rawInput, digest)) {
                written = Files.copy(digestInput, target);
            }
            sha256 = IdGenerator.sha256Hex(digest.digest());
            // 安全修复（M-1）：不传客户端声明的 Content-Type，避免被伪造成 text/html 等可执行类型
            detectedMime = MimeSniffer.detect(readHead(target), displayName);
        } catch (IOException ex) {
            // M-9：对外只返回稳定错误码 + 通用文案，绝不把 ex.getMessage() 拼进响应
            //（其内容常含服务端绝对路径 / 磁盘信息）。原始异常只进日志，带 traceId 便于关联。
            String traceId = TraceIdFilter.currentTraceId();
            log.error("文件落盘失败 [traceId={}] fileId={} target={}", traceId, fileId, target, ex);
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    ErrorCode.INTERNAL_ERROR.getDefaultMessage());
        } catch (NoSuchAlgorithmException ex) {
            String traceId = TraceIdFilter.currentTraceId();
            log.error("SHA-256 算法不可用 [traceId={}]", traceId, ex);
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    ErrorCode.INTERNAL_ERROR.getDefaultMessage());
        }

        // 配额条件更新：只有 used_bytes + size <= quota_bytes 才会成功
        int quotaUpdated = workspaceMapper.update(null, Wrappers.<FileWorkspace>lambdaUpdate()
                .eq(FileWorkspace::getWorkspaceId, workspace.getWorkspaceId())
                .apply("used_bytes + {0} <= quota_bytes", written)
                .setSql("used_bytes = used_bytes + " + written));
        if (quotaUpdated != 1) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 清理失败不影响业务错误返回
            }
            throw new BizException(ErrorCode.QUOTA_EXCEEDED);
        }

        FileObject object = new FileObject();
        object.setFileId(fileId);
        object.setOwnerId(ownerId);
        object.setWorkspaceId(workspace.getWorkspaceId());
        object.setFolderId(blankToNull(folderId));
        object.setDisplayName(displayName);
        object.setMimeType(file.getContentType() == null ? "application/octet-stream" : file.getContentType());
        object.setDetectedMimeType(detectedMime);
        object.setSizeBytes(written);
        object.setSha256(sha256);
        object.setStorageRelPath(relativePath);
        object.setCurrentVersionNo(1);
        object.setStatus("ACTIVE");
        fileObjectMapper.insert(object);

        FileVersion version = new FileVersion();
        version.setFileVersionId(IdGenerator.nextId("flv_"));
        version.setOwnerId(ownerId);
        version.setFileId(fileId);
        version.setVersionNo(1);
        version.setSizeBytes(written);
        version.setSha256(sha256);
        version.setStorageRelPath(relativePath);
        version.setCreatedByActor("USER:" + ownerId);
        fileVersionMapper.insert(version);

        recordAudit(ownerId, "file.upload", "FILE_OBJECT", fileId,
                Map.of("displayName", displayName, "sizeBytes", written, "detectedMime", detectedMime));

        return toView(object);
    }

    // ---------------------------------------------------------------- 列表 / 删除

    public FileDtos.FileListResponse list(String workspaceId, String folderId, String cursor, Integer limit) {
        String ownerId = CurrentUserContext.requireUserId();
        FileWorkspace workspace = requireWorkspace(ownerId, workspaceId);
        List<FileObject> rows = fileObjectMapper.selectList(Wrappers.<FileObject>lambdaQuery()
                .eq(FileObject::getOwnerId, ownerId)
                .eq(FileObject::getWorkspaceId, workspace.getWorkspaceId())
                .eq(FileObject::getStatus, "ACTIVE")
                .eq(folderId != null && !folderId.isBlank(), FileObject::getFolderId, folderId)
                .orderByDesc(FileObject::getCreatedAt));
        List<FileDtos.FileObjectView> views = rows.stream().map(this::toView).toList();
        var page = Paging.slice(views, cursor, limit);
        return new FileDtos.FileListResponse(
                page.items(),
                page.nextCursor(),
                page.hasMore(),
                page.total(),
                workspace.getUsedBytes(),
                workspace.getQuotaBytes(),
                workspace.getWorkspaceId()
        );
    }

    @Transactional
    public void delete(String fileId) {
        String ownerId = CurrentUserContext.requireUserId();
        FileObject object = requireOwnedFile(fileId, ownerId);
        if (!"ACTIVE".equals(object.getStatus())) {
            throw BizException.notFoundOrUnauthorized();
        }
        fileObjectMapper.update(null, Wrappers.<FileObject>lambdaUpdate()
                .eq(FileObject::getFileId, fileId)
                .eq(FileObject::getStatus, "ACTIVE")
                .set(FileObject::getStatus, "RECYCLED")
                .set(FileObject::getDeletedAt, utcNow())
                .set(FileObject::getUpdatedAt, utcNow()));

        long size = object.getSizeBytes() == null ? 0L : object.getSizeBytes();
        workspaceMapper.update(null, Wrappers.<FileWorkspace>lambdaUpdate()
                .eq(FileWorkspace::getWorkspaceId, object.getWorkspaceId())
                .setSql("used_bytes = GREATEST(0, used_bytes - " + size + ")"));

        recordAudit(ownerId, "file.delete", "FILE_OBJECT", fileId, Map.of("sizeBytes", size));
    }

    // ---------------------------------------------------------------- 供 FilePort / 下载使用

    public FileObject requireOwnedFile(String fileId, String ownerId) {
        FileObject object = fileObjectMapper.selectById(fileId);
        if (object == null || !ownerId.equals(object.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return object;
    }

    public Path resolveStoragePath(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw BizException.notFoundOrUnauthorized();
        }
        String rootDir = properties.getStorage() == null ? "./data/storage" : properties.getStorage().getRootDir();
        Path root = Path.of(rootDir).toAbsolutePath().normalize();
        Path resolved = root.resolve(relativePath).normalize();
        if (!resolved.startsWith(root)) {
            throw BizException.notFoundOrUnauthorized();
        }
        return resolved;
    }

    public FileDtos.FileObjectView toView(FileObject object) {
        return new FileDtos.FileObjectView(
                object.getFileId(),
                object.getWorkspaceId(),
                object.getFolderId(),
                object.getDisplayName(),
                object.getMimeType(),
                object.getDetectedMimeType(),
                object.getSizeBytes(),
                object.getSha256(),
                object.getCurrentVersionNo(),
                object.getStatus(),
                object.getCreatedAt() == null ? null : object.getCreatedAt().toInstant(ZoneOffset.UTC)
        );
    }

    // ---------------------------------------------------------------- 内部工具

    private String buildRelativePath(String ownerId, String fileId, String extension) {
        LocalDateTime now = utcNow();
        String year = String.valueOf(now.getYear());
        String month = String.format(Locale.ROOT, "%02d", now.getMonthValue());
        return ownerId + "/" + year + "/" + month + "/" + fileId + extension;
    }

    private String extractExtension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (ext.isEmpty() || ext.length() > 10) {
            return "";
        }
        return "." + ext;
    }

    private String sanitizeDisplayName(String originalName) {
        String name = originalName.replace("\\", "/");
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.trim();
        if (name.isEmpty()) {
            name = "unnamed.bin";
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }

    private byte[] readHead(Path path) throws IOException {
        byte[] head = new byte[16];
        try (InputStream input = Files.newInputStream(path)) {
            int read = input.read(head);
            if (read < head.length) {
                byte[] smaller = new byte[Math.max(read, 0)];
                System.arraycopy(head, 0, smaller, 0, Math.max(read, 0));
                return smaller;
            }
        }
        return head;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private void recordAudit(String ownerId, String action, String targetType, String targetId,
                             Map<String, Object> meta) {
        try {
            auditPort.recordEvent(new AuditPort.AuditCommand(
                    ownerId, "USER", ownerId, "file", action, targetType, targetId,
                    "ALLOW", null, meta, null, null));
        } catch (RuntimeException ignored) {
            // 审计失败不阻断
        }
    }
}
