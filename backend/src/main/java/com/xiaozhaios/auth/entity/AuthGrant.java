package com.xiaozhaios.auth.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 作用域授权表 auth_grant */
@Data
@TableName("auth_grant")
public class AuthGrant {

    @TableId
    private String grantId;
    private String ownerId;
    private String granteeType;
    private String resourceDomain;
    private String resourceScopeRef;
    private String actionScope;
    private String destination;
    private Long grantVersion;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
