package com.xiaozhaios.provider.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 敏感凭据保险箱实体，对应表 {@code sys_secret_vault}。
 * 由 Worker-AI 的 provider 模块独占读写（见 CONTRACT §5）。
 */
@Data
@TableName("sys_secret_vault")
public class SecretVaultEntry {

    @TableId(value = "secret_ref_id", type = IdType.INPUT)
    private String secretRefId;

    private String ownerId;

    /** AI_PROVIDER_KEY 等用途标识 */
    private String purpose;

    /** AES-256-GCM 密文（含 16 字节 GCM Tag） */
    private byte[] cipherText;

    /** 12 字节随机 IV */
    private byte[] iv;

    private Integer keyVersion;

    private String maskedDisplay;

    /** ACTIVE | REVOKED */
    private String status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
