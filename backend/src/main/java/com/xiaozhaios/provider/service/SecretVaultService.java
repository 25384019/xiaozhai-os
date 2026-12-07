package com.xiaozhaios.provider.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.kernel.crypto.AesGcmCryptoService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.entity.SecretVaultEntry;
import com.xiaozhaios.provider.mapper.SecretVaultMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 供应商密钥保险箱服务：负责 {@code sys_secret_vault} 的加密写入、解密读取与吊销。
 *
 * <p>安全不变量：
 * <ul>
 *   <li>明文密钥只在内存中短暂存在，永不落库、永不返回前端；</li>
 *   <li>密文使用 AES-256-GCM（12 字节随机 IV + 128-bit Tag），主密钥由环境变量 {@code APP_MASTER_KEY} 派生；</li>
 *   <li>列表与详情接口只回显 {@code masked_display}。</li>
 * </ul>
 */
@Service
public class SecretVaultService {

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
     */
    public String loadPlaintext(String ownerId, String secretRefId) {
        SecretVaultEntry entry = requireOwnedActive(ownerId, secretRefId);
        return cryptoService.decrypt(entry.getCipherText(), entry.getIv());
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
}
