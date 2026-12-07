package com.xiaozhaios.kernel.port.in;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Inbound port exposed by `file` module for cross-module callers (KB Import, Music Stream, Agent Tools).
 * All methods enforce ownerId ownership and live ACTIVE status check.
 */
public interface FilePort {

    Optional<FileMetaSnapshot> getActiveFileMeta(String ownerId, String fileId);

    /**
     * Resolves verified local storage path for an ACTIVE file owned by ownerId.
     * Throws 404 BizException if file does not exist, is deleted, or belongs to another user.
     */
    Path resolveAuthorizedFilePath(String ownerId, String fileId);

    record FileMetaSnapshot(
            String fileId,
            String workspaceId,
            String displayName,
            String mimeType,
            String detectedMimeType,
            long sizeBytes,
            String sha256,
            String status
    ) {
    }
}
