package com.xiaozhaios.kernel.crypto;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * AES-256-GCM encryption service for sys_secret_vault.
 * Stores 12-byte random IV separately; GCM 128-bit auth tag is appended inside cipherText.
 */
@Service
public class AesGcmCryptoService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final SecureRandom secureRandom = new SecureRandom();
    private final SecretKey masterKey;
    private final int keyVersion;

    public AesGcmCryptoService(XiaoZhaiProperties properties) {
        this.keyVersion = properties.getSecurity().getKeyVersion();
        this.masterKey = deriveAes256Key(properties.getSecurity().getMasterKey());
    }

    public EncryptedSecret encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("Plaintext secret cannot be null");
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedSecret(cipherText, iv, keyVersion, maskSecret(plaintext));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-256-GCM encryption failed", e);
        }
    }

    public String decrypt(byte[] cipherText, byte[] iv) {
        if (cipherText == null || iv == null || iv.length != IV_LENGTH_BYTES) {
            throw new IllegalArgumentException("Invalid cipherText or 12-byte IV");
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] plainBytes = cipher.doFinal(cipherText);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-256-GCM decryption failed", e);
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
        return keyVersion;
    }

    private static SecretKey deriveAes256Key(String rawKey) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = sha256.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to derive AES-256 master key", e);
        }
    }

    public record EncryptedSecret(
            byte[] cipherText,
            byte[] iv,
            int keyVersion,
            String maskedDisplay
    ) {
    }
}
