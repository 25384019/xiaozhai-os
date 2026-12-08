package com.xiaozhaios.provider.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.kernel.crypto.AesGcmCryptoService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.entity.SecretVaultEntry;
import com.xiaozhaios.provider.mapper.SecretVaultMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 供应商密钥保险箱服务：负责 {@code sys_secret_vault} 的加密写入、解密读取、吊销与密钥轮换重加密。
 *
 * <p>安全不变量：
 * <ul>
 *   <li>明文密钥只在内存中短暂存在，永不落库、永不返回前端；</li>
 *   <li>密文使用 AES-256-GCM（12 字节随机 IV + 128-bit Tag），主密钥由密钥环按版本选用；</li>
 *   <li>解密**必须**使用记录里的 {@code key_version}（H-1 修复），轮换后旧密文仍可读；</li>
 *   <li>列表与详情接口只回显 {@code masked_display}。</li>
 * </ul>
 *
 * <p>重加密（migrate）通路：
 * {@link #reEncrypt(String, String)} 单条升级到当前版本，
 * {@link #reEncryptAll()} 全量升级并逐条容错。
 * 两者都是幂等的：已是当前版本的记录直接跳过，不重写任何字段。
 * 任何一步失败都在写库之前抛出，旧密文保持不变，不会丢数据。</p>
 */
@Service
public class SecretVaultService {

    private static final Logger log = LoggerFactory.getLogger(SecretVaultService.class);

    private static final String PURPOSE_AI_PROVIDER_KEY = "AI_PROVIDER_KEY";
    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_REVOKED = "REVOKED";

    private final SecretVaultMapper secretVaultMapper;
    private final AesGcmCryptoService cryptoService;

    public SecretVaultService(SecretVaultMapper secretVaultMapper, AesGcmCryptoService cryptoService) {
        this.secretVaultMapper = secretVaultMapper;
        this.cryptoService = cryptoService;
    }

    /**
     * 加密保存密钥，返回新生成的 {@code sec_} 引用 ID。
     */
    @Transactional
    public String storeProviderKey(String ownerId, String plaintextKey) {
        if (plaintextKey == null || plaintextKey.isBlank()) {
            throw new BizException(com.xiaozhaios.kernel.exception.ErrorCode.VALIDATION_ERROR, "apiKey 不能为空");
        }
        AesGcmCryptoService.EncryptedSecret encrypted = cryptoService.encrypt(plaintextKey.trim());
        LocalDateTime now = utcNow();

        SecretVaultEntry entry = new SecretVaultEntry();
        entry.setSecretRefId(IdGenerator.nextId("sec_"));
        entry.setOwnerId(ownerId);
        entry.setPurpose(PURPOSE_AI_PROVIDER_KEY);
        entry.setCipherText(encrypted.cipherText());
        entry.setIv(encrypted.iv());
        entry.setKeyVersion(encrypted.keyVersion());
        entry.setMaskedDisplay(encrypted.maskedDisplay());
        entry.setStatus(STATUS_ACTIVE);
        entry.setCreatedAt(now);
        entry.setUpdatedAt(now);
        secretVaultMapper.insert(entry);
        return entry.getSecretRefId();
    }

    /**
     * 解密读取密钥明文（仅限 owner 本人、且状态 ACTIVE）。越权统一 404 隐身。
     *
     * <p>按记录中的 {@code key_version} 选键，主密钥轮换后旧密文依然可读。</p>
     */
    public String loadPlaintext(String ownerId, String secretRefId) {
        SecretVaultEntry entry = requireOwnedActive(ownerId, secretRefId);
        return cryptoService.decrypt(entry.getCipherText(), entry.getIv(), entry.getKeyVersion());
    }

    /**
     * 返回掩码展示串（如 {@code sk-***9f2a}）；不存在或已吊销返回 {@code ***}。
     */
    public String maskedDisplay(String ownerId, String secretRefId) {
        if (secretRefId == null) {
            return "***";
        }
        SecretVaultEntry entry = secretVaultMapper.selectOne(new LambdaQueryWrapper<SecretVaultEntry>()
                .eq(SecretVaultEntry::getSecretRefId, secretRefId)
                .eq(SecretVaultEntry::getOwnerId, ownerId));
        return entry == null || entry.getMaskedDisplay() == null ? "***" : entry.getMaskedDisplay();
    }

    /**
     * 吊销密钥（逻辑删除，保留历史记录用于审计）。
     */
    @Transactional
    public void revoke(String ownerId, String secretRefId) {
        if (secretRefId == null) {
            return;
        }
        SecretVaultEntry entry = secretVaultMapper.selectOne(new LambdaQueryWrapper<SecretVaultEntry>()
                .eq(SecretVaultEntry::getSecretRefId, secretRefId)
                .eq(SecretVaultEntry::getOwnerId, ownerId));
        if (entry == null) {
            return;
        }
        entry.setStatus(STATUS_REVOKED);
        entry.setUpdatedAt(utcNow());
        secretVaultMapper.updateById(entry);
    }

    /**
     * 单条重加密：把指定密钥升级到当前主密钥版本并更新记录。
     *
     * <p>幂等：记录已是当前版本时返回 {@code skipped=true}，不写库。
     * 失败安全：先解密、再加密、最后才落库；任一步异常都会在 UPDATE 之前抛出，旧密文原样保留。</p>
     */
    @Transactional
    public RekeyOutcome reEncrypt(String ownerId, String secretRefId) {
        if (secretRefId == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        SecretVaultEntry entry = secretVaultMapper.selectOne(new LambdaQueryWrapper<SecretVaultEntry>()
                .eq(SecretVaultEntry::getSecretRefId, secretRefId)
                .eq(SecretVaultEntry::getOwnerId, ownerId));
        if (entry == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        return reEncryptEntry(entry);
    }

    /**
     * 全量重加密（运维/轮换入口）。
     *
     * <p>逐条独立容错：单条失败只记入 {@code failures}，不影响其它记录，也不改动失败记录的旧密文。</p>
     */
    public RekeySummary reEncryptAll() {
        List<SecretVaultEntry> entries = secretVaultMapper.selectList(new LambdaQueryWrapper<>());
        int migrated = 0;
        int skipped = 0;
        int failed = 0;
        List<RekeyOutcome> failures = new ArrayList<>();
        for (SecretVaultEntry entry : entries) {
            try {
                RekeyOutcome outcome = reEncryptEntry(entry);
                if (outcome.migrated()) {
                    migrated++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException ex) {
                failed++;
                failures.add(new RekeyOutcome(entry.getSecretRefId(), false, entry.getKeyVersion(),
                        cryptoService.getKeyVersion(), true, ex.getMessage()));
                log.error("密钥重加密失败，旧密文保持不变 secretRefId={} keyVersion={}",
                        entry.getSecretRefId(), entry.getKeyVersion(), ex);
            }
        }
        log.info("密钥环重加密完成：扫描 {}，升级 {}，跳过 {}，失败 {}",
                entries.size(), migrated, skipped, failed);
        return new RekeySummary(entries.size(), migrated, skipped, failed, failures);
    }

    /**
     * 内部单条升级逻辑。返回 migrated=true 表示确实写库；false 表示已是当前版本（幂等跳过）。
     */
    private RekeyOutcome reEncryptEntry(SecretVaultEntry entry) {
        int targetVersion = cryptoService.getKeyVersion();
        Integer fromVersion = entry.getKeyVersion();
        if (Objects.equals(fromVersion, targetVersion)) {
            return new RekeyOutcome(entry.getSecretRefId(), false, fromVersion, targetVersion, false, null);
        }
        // 先用记录里的版本解密（失败会直接抛出，不触碰任何字段）
        String plaintext = cryptoService.decrypt(entry.getCipherText(), entry.getIv(), fromVersion);
        // 再用当前版本重新加密
        AesGcmCryptoService.EncryptedSecret encrypted = cryptoService.encrypt(plaintext);

        entry.setCipherText(encrypted.cipherText());
        entry.setIv(encrypted.iv());
        entry.setKeyVersion(encrypted.keyVersion());
        entry.setUpdatedAt(utcNow());
        secretVaultMapper.updateById(entry);
        return new RekeyOutcome(entry.getSecretRefId(), true, fromVersion, targetVersion, false, null);
    }

    private SecretVaultEntry requireOwnedActive(String ownerId, String secretRefId) {
        SecretVaultEntry entry = secretVaultMapper.selectOne(new LambdaQueryWrapper<SecretVaultEntry>()
                .eq(SecretVaultEntry::getSecretRefId, secretRefId)
                .eq(SecretVaultEntry::getOwnerId, ownerId));
        if (entry == null || !STATUS_ACTIVE.equals(entry.getStatus())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return entry;
    }

    static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /** 单条重加密结果。{@code error} 仅在全量重加密的失败明细里出现。 */
    public record RekeyOutcome(
            String secretRefId,
            boolean migrated,
            Integer fromVersion,
            int toVersion,
            boolean failed,
            String error
    ) {
    }

    /** 全量重加密汇总。 */
    public record RekeySummary(
            int scanned,
            int migrated,
            int skipped,
            int failed,
            List<RekeyOutcome> failures
    ) {
    }
}
