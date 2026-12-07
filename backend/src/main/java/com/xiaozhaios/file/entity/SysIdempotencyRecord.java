package com.xiaozhaios.file.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.time.LocalDateTime;

/**
 * 接口幂等记录实体（表 {@code sys_idempotency_record}）。
 *
 * <p>唯一键 {@code uk(owner_id, scope, idempotency_key)} 是并发防重的核心：
 * 同一用户在同一作用域下用同一个 Idempotency-Key 提交多次，只有第一次能插入成功。</p>
 *
 * <p>状态机：{@code PROCESSING | COMPLETED | FAILED}。
 * PROCESSING 表示仍在处理中（此时同 key 再提交应 409 让客户端稍后重试），
 * COMPLETED 表示已成功完成（同 key 再提交重放结果），
 * FAILED 表示上次失败（允许同 key 重新尝试）。</p>
 */
@TableName(value = "sys_idempotency_record", autoResultMap = true)
public class SysIdempotencyRecord {

    @TableId(type = IdType.INPUT)
    private String recordId;

    private String ownerId;

    private String scope;

    private String idempotencyKey;

    private String payloadHash;

    private String status;

    private String responseSnapshotJson;

    private LocalDateTime expiresAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getRecordId() { return recordId; }
    public void setRecordId(String recordId) { this.recordId = recordId; }
    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String ownerId) { this.ownerId = ownerId; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getPayloadHash() { return payloadHash; }
    public void setPayloadHash(String payloadHash) { this.payloadHash = payloadHash; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getResponseSnapshotJson() { return responseSnapshotJson; }
    public void setResponseSnapshotJson(String responseSnapshotJson) { this.responseSnapshotJson = responseSnapshotJson; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}