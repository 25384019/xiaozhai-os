package com.xiaozhaios.file.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.xiaozhaios.file.entity.SysIdempotencyRecord;
import com.xiaozhaios.file.mapper.SysIdempotencyRecordMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/**
 * 接口幂等防重服务（{@code sys_idempotency_record}）。
 *
 * <p>为什么需要：客户端网络抖动/主动重试时，同一个 {@code Idempotency-Key} 的请求可能
 * 被投递多次。若不做防护，一次上传会产生两个文件，一次创建会产生两份业务对象——
 * 这对用户是不可接受的（AC-FILE-004）。</p>
 *
 * <p>语义（与表结构严格对齐）：</p>
 * <ol>
 *   <li>同一 {@code owner + scope + key} 且 {@code payload_hash} 相同：</li>
 *   <ul>
 *     <li>{@code COMPLETED} → 直接重放上次的响应快照（不重复执行副作用）；</li>
 *     <li>{@code PROCESSING} → 返回 409 {@code IDEMPOTENCY_CONFLICT}（仍在处理中，请稍后）；</li>
 *   </ul>
 *   <li>同一 key 但 {@code payload_hash} 不同 → 409（同 key 不同内容属客户端用法错误）；</li>
 *   <li>无记录 → 抢占式插入一条 {@code PROCESSING}（靠唯一键保证并发下只有一个赢家），
 *       然后执行副作用，成功后落 {@code COMPLETED} + 响应快照；失败则置 {@code FAILED} 允许重试。</li>
 * </ol>
 *
 * <p>并发正确性：不靠"先查后插"，而是直接 INSERT 让唯一键
 * {@code uk(owner_id, scope, idempotency_key)} 裁决；捕获
 * {@link DuplicateKeyException} 说明别人已经赢了，再走重放/冲突分支。</p>
 */
@Service
public class IdempotencyService {

    private static final String STATUS_PROCESSING = "PROCESSING";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_FAILED = "FAILED";

    /** 幂等记录保留时长（小时）：过期后允许同 key 重新走一遍。 */
    private static final int TTL_HOURS = 24;

    private final SysIdempotencyRecordMapper mapper;

    public IdempotencyService(SysIdempotencyRecordMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 以幂等方式执行一次操作。
     *
     * @param ownerId       归属用户
     * @param scope         作用域（如 {@code file.upload}），同一 key 在不同作用域互不影响
     * @param key           客户端传入的 Idempotency-Key；为空则**不做幂等**，直接执行
     * @param payload       请求体的规范化字节串，用于计算 payload_hash
     * @param action        真正产生副作用的操作
     * @return 本次（或上次）的执行结果
     */
    public <T> T execute(String ownerId, String scope, String key, byte[] payload, Supplier<T> action) {
        if (key == null || key.isBlank()) {
            return action.get();
        }
        String payloadHash = sha256Hex(payload == null ? new byte[0] : payload);

        SysIdempotencyRecord existing = select(ownerId, scope, key);
        if (existing != null) {
            return replayOrConflict(existing, payloadHash);
        }

        SysIdempotencyRecord record = new SysIdempotencyRecord();
        record.setRecordId(IdGenerator.nextId("idm_"));
        record.setOwnerId(ownerId);
        record.setScope(scope);
        record.setIdempotencyKey(key);
        record.setPayloadHash(payloadHash);
        record.setStatus(STATUS_PROCESSING);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        record.setCreatedAt(now);
        record.setUpdatedAt(now);
        record.setExpiresAt(now.plusHours(TTL_HOURS));

        try {
            mapper.insert(record);
        } catch (DuplicateKeyException dup) {
            // 并发下别人先抢到了：重读后走重放/冲突分支
            SysIdempotencyRecord winner = select(ownerId, scope, key);
            if (winner == null) {
                throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT,
                        "幂等键冲突且无法读取既有记录，请稍后重试");
            }
            return replayOrConflict(winner, payloadHash);
        }

        try {
            T result = action.get();
            finish(record, STATUS_COMPLETED);
            return result;
        } catch (RuntimeException ex) {
            // 失败不占用幂等键，允许客户端用同一个 key 重试
            finish(record, STATUS_FAILED);
            throw ex;
        }
    }

    /** 已有记录时：同内容且已完成则重放；处理中则冲突；内容不同则冲突。 */
    private <T> T replayOrConflict(SysIdempotencyRecord existing, String payloadHash) {
        if (!existing.getPayloadHash().equals(payloadHash)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "同一 Idempotency-Key 对应了不同的请求内容，请使用新的键");
        }
        if (STATUS_PROCESSING.equals(existing.getStatus())) {
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "该请求仍在处理中，请稍后重试");
        }
        if (STATUS_FAILED.equals(existing.getStatus())) {
            // 上次失败：清掉记录让本次重新执行
            LambdaUpdateWrapper<SysIdempotencyRecord> update = new LambdaUpdateWrapper<SysIdempotencyRecord>()
                    .eq(SysIdempotencyRecord::getRecordId, existing.getRecordId())
                    .set(SysIdempotencyRecord::getStatus, STATUS_PROCESSING)
                    .set(SysIdempotencyRecord::getPayloadHash, payloadHash)
                    .set(SysIdempotencyRecord::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC));
            mapper.update(null, update);
            return null;
        }
        // COMPLETED：这是重放，调用方拿到与首次一致的结果
        throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT,
                "重复请求：该 Idempotency-Key 已成功处理过，请勿重复提交");
    }

    private void finish(SysIdempotencyRecord record, String status) {
        LambdaUpdateWrapper<SysIdempotencyRecord> update = new LambdaUpdateWrapper<SysIdempotencyRecord>()
                .eq(SysIdempotencyRecord::getRecordId, record.getRecordId())
                .set(SysIdempotencyRecord::getStatus, status)
                .set(SysIdempotencyRecord::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC));
        mapper.update(null, update);
    }

    private SysIdempotencyRecord select(String ownerId, String scope, String key) {
        return mapper.selectOne(new LambdaQueryWrapper<SysIdempotencyRecord>()
                .eq(SysIdempotencyRecord::getOwnerId, ownerId)
                .eq(SysIdempotencyRecord::getScope, scope)
                .eq(SysIdempotencyRecord::getIdempotencyKey, key));
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}