package com.xiaozhaios.kernel.crypto;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Map;

/**
 * AES-256-GCM encryption service for sys_secret_vault.
 * Stores 12-byte random IV separately; GCM 128-bit auth tag is appended inside cipherText.
 *
 * <p>H-1 修复：解密按密文记录中的 {@code key_version} 从 {@link MasterKeyRing} 选键，
 * 不再固定使用当前密钥；因此主密钥轮换后旧密文仍可解密。</p>
 */
@Service
public class AesGcmCryptoService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final SecureRandom secureRandom = new SecureRandom();
    private final MasterKeyRing keyRing;

    @Autowired
    public AesGcmCryptoService(MasterKeyRing keyRing) {
        this.keyRing = keyRing;
    }

    /**
     * 兼容构造器：直接用单密钥配置构造（保留给单元测试与历史调用方）。
     * 等价的单密钥环行为与旧实现完全一致。
     */
    public AesGcmCryptoService(XiaoZhaiProperties properties) {
        this(new MasterKeyRing(Map.of(), properties.getSecurity().getKeyVersion(),
                properties.getSecurity().getMasterKey(), false));
    }

    public EncryptedSecret encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("Plaintext secret cannot be null");
        }
        try {
            int version = keyRing.currentVersion();
            return encryptWith(plaintext, version, keyRing.currentKey());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-256-GCM encryption failed", e);
        }
    }

    /**
     * 兼容旧调用方：使用当前版本的密钥解密。
     *
     * @deprecated 新代码请使用 {@link #decrypt(byte[], byte[], Integer)} 传入记录中的 key_version
     */
    @Deprecated
    public String decrypt(byte[] cipherText, byte[] iv) {
        return decrypt(cipherText, iv, keyRing.currentVersion());
    }

    /**
     * 按密文记录中的密钥版本解密。{@code keyVersion} 为空（历史脏数据）时回退到当前版本。
     */
    public String decrypt(byte[] cipherText, byte[] iv, Integer keyVersion) {
        if (cipherText == null || iv == null || iv.length != IV_LENGTH_BYTES) {
            throw new IllegalArgumentException("Invalid cipherText or 12-byte IV");
        }
        SecretKey key = keyRing.keyFor(keyVersion);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] plainBytes = cipher.doFinal(cipherText);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-256-GCM decryption failed (keyVersion="
                    + (keyVersion == null ? keyRing.currentVersion() : keyVersion) + ")", e);
        }
    }

    public static String maskSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            return "***";
        }
        String trimmed = secret.trim();
        if (trimmed.length() <= 6) {
            return "***";
        }
        String prefix = trimmed.length() >= 10 ? trimmed.substring(0, 3) : "";
        String suffix = trimmed.substring(trimmed.length() - 4);
        return prefix + "***" + suffix;
    }

    public int getKeyVersion() {
        return keyRing.currentVersion();
    }

    public MasterKeyRing getKeyRing() {
        return keyRing;
    }

    private EncryptedSecret encryptWith(String plaintext, int version, SecretKey key) throws GeneralSecurityException {
        byte[] iv = new byte[IV_LENGTH_BYTES];
        secureRandom.nextBytes(iv);

        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
        byte[] cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return new EncryptedSecret(cipherText, iv, version, maskSecret(plaintext));
    }

    public record EncryptedSecret(
            byte[] cipherText,
            byte[] iv,
            int keyVersion,
            String maskedDisplay
    ) {
    }
}
