package com.xiaozhaios.auth.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 用户主表 sys_user */
@Data
@TableName("sys_user")
public class SysUser {

    @TableId
    private String userId;
    private String username;
    private String passwordHash;
    private String role;
    private String status;
    private String timezone;
    private Long quotaBytes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
