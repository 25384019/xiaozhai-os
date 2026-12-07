package com.xiaozhaios.auth.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 认证会话表 auth_session：只存 Bearer Token 的 SHA-256，绝不存明文 */
@Data
@TableName("auth_session")
public class AuthSession {

    @TableId
    private String sessionId;
    private String ownerId;
    private String deviceLabel;
    private String tokenHash;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime lastSeenAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
