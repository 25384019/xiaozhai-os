package com.xiaozhaios.file.service;

import com.xiaozhaios.file.entity.FileObject;
import com.xiaozhaios.file.mapper.FileObjectMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.port.in.FilePort;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * FilePort 实现：所有跨模块读取都必须校验 owner + ACTIVE，越权/不存在统一 404 隐身。
 */
@Service
public class FilePortImpl implements FilePort {

    private final FileObjectMapper fileObjectMapper;
    private final FileService fileService;

    public FilePortImpl(FileObjectMapper fileObjectMapper, FileService fileService) {
        this.fileObjectMapper = fileObjectMapper;
        this.fileService = fileService;
    }

    @Override
    public Optional<FileMetaSnapshot> getActiveFileMeta(String ownerId, String fileId) {
        FileObject object = fileObjectMapper.selectById(fileId);
        if (object == null || !object.getOwnerId().equals(ownerId) || !"ACTIVE".equals(object.getStatus())) {
            return Optional.empty();
        }
        return Optional.of(new FileMetaSnapshot(
                object.getFileId(),
                object.getWorkspaceId(),
                object.getDisplayName(),
                object.getMimeType(),
                object.getDetectedMimeType(),
                object.getSizeBytes() == null ? 0L : object.getSizeBytes(),
                object.getSha256(),
                object.getStatus()
        ));
    }

    @Override
    public Path resolveAuthorizedFilePath(String ownerId, String fileId) {
        FileObject object = fileObjectMapper.selectById(fileId);
        if (object == null || !object.getOwnerId().equals(ownerId) || !"ACTIVE".equals(object.getStatus())) {
            throw BizException.notFoundOrUnauthorized();
        }
        Path path = fileService.resolveStoragePath(object.getStorageRelPath());
        if (!Files.isReadable(path) || !Files.isRegularFile(path)) {
            throw BizException.notFoundOrUnauthorized();
        }
        return path;
    }
}
