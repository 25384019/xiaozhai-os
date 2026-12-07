package com.xiaozhaios.file.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 个人文件工作区 file_workspace */
@Data
@TableName("file_workspace")
public class FileWorkspace {

    @TableId
    private String workspaceId;
    private String ownerId;
    private String name;
    private Long quotaBytes;
    private Long usedBytes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
