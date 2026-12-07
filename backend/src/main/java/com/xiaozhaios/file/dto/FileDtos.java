package com.xiaozhaios.file.dto;

import java.time.Instant;
import java.util.List;

/**
 * file 模块请求 / 响应体。
 */
public final class FileDtos {

    private FileDtos() {
    }

    /** OpenAPI FileObject + 少量便于前端展示的附加字段 */
    public record FileObjectView(
            String fileId,
            String workspaceId,
            String folderId,
            String displayName,
            String mimeType,
            String detectedMimeType,
            Long sizeBytes,
            String sha256,
            Integer currentVersionNo,
            String status,
            Instant createdAt
    ) {
    }

    /** 文件列表（含配额信息，便于前端画进度条） */
    public record FileListResponse(
            List<FileObjectView> items,
            String nextCursor,
            boolean hasMore,
            Long total,
            Long usedBytes,
            Long quotaBytes,
            String workspaceId
    ) {
    }
}
