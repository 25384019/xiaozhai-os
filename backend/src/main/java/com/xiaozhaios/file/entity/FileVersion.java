package com.xiaozhaios.file.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 文件不可变版本历史 file_version */
@Data
@TableName("file_version")
public class FileVersion {

    @TableId
    private String fileVersionId;
    private String ownerId;
    private String fileId;
    private Integer versionNo;
    private Long sizeBytes;
    private String sha256;
    private String storageRelPath;
    private String idempotencyKey;
    private String createdByActor;
    private LocalDateTime createdAt;
}
