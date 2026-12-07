package com.xiaozhaios.file.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 文件元数据主表 file_object */
@Data
@TableName("file_object")
public class FileObject {

    @TableId
    private String fileId;
    private String ownerId;
    private String workspaceId;
    private String folderId;
    private String displayName;
    private String mimeType;
    private String detectedMimeType;
    private Long sizeBytes;
    private String sha256;
    private String storageRelPath;
    private Integer currentVersionNo;
    private String status;
    private String sourceTaskRunId;
    private LocalDateTime deletedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
