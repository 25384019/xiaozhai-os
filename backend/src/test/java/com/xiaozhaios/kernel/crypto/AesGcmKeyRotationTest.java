package com.xiaozhaios.kernel.crypto;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * H-1 回归测试：主密钥轮换后，旧密文必须仍可按记录中的 key_version 解密。
 */
class AesGcmKeyRotationTest {

    private static final String OLD_KEY = "old-master-key-v1-0123456789abcdef";   // 33 字节
    private static final String NEW_KEY = "new-master-key-v2-0123456789abcdef";   // 33 字节
    private static final String SECRET = "sk-live-rotation-1234567890abcdef";

    @Test
    void oldCiphertextIsStillReadableAfterKeyRotation() {
        // 轮换前：只有 v1，当前写入版本 v1
        MasterKeyRing before = new MasterKeyRing(Map.of(1, OLD_KEY), 1, null, false);
        AesGcmCryptoService oldCrypto = new AesGcmCryptoService(before);
        AesGcmCryptoService.EncryptedSecret oldRecord = oldCrypto.encrypt(SECRET);
        assertEquals(1, oldRecord.keyVersion());

        // 轮换后：v1 保留为历史密钥，v2 成为当前写入版本
        MasterKeyRing after = new MasterKeyRing(Map.of(1, OLD_KEY, 2, NEW_KEY), 2, null, false);
        AesGcmCryptoService newCrypto = new AesGcmCryptoService(after);

        // 关键断言：按记录中的 key_version=1 选键，旧密文仍可读
        assertEquals(SECRET, newCrypto.decrypt(oldRecord.cipherText(), oldRecord.iv(), oldRecord.keyVersion()));
        // 兼容入口（不传版本）用的是当前版本 v2 —— 恰好证明「只用当前密钥」会失败
        assertThrows(IllegalStateException.class,
                () -> newCrypto.decrypt(oldRecord.cipherText(), oldRecord.iv()));
    }

    @Test
    void newCiphertextUsesCurrentVersionAndRoundTrips() {
        MasterKeyRing ring = new MasterKeyRing(Map.of(1, OLD_KEY, 2, NEW_KEY), 2, null, false);
        AesGcmCryptoService crypto = new AesGcmCryptoService(ring);

        AesGcmCryptoService.EncryptedSecret record = crypto.encrypt(SECRET);
        assertEquals(2, record.keyVersion());
        assertEquals(SECRET, crypto.decrypt(record.cipherText(), record.iv(), record.keyVersion()));
        assertEquals(12, record.iv().length);
        assertEquals(SECRET.length(), record.cipherText().length - 16, "GCM 密文长度应为明文 + 16 字节 tag");
    }

    @Test
    void unknownKeyVersionFailsWithClearMessageInsteadOfMisDecrypting() {
        MasterKeyRing onlyCurrent = new MasterKeyRing(Map.of(2, NEW_KEY), 2, null, false);
        AesGcmCryptoService crypto = new AesGcmCryptoService(onlyCurrent);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> crypto.decrypt(new byte[]{1, 2, 3}, new byte[12], 1));
        assertTrue(ex.getMessage().contains("不存在版本 v1"), ex.getMessage());
    }

    @Test
    void nullKeyVersionFallsBackToCurrentForLegacyRows() {
        MasterKeyRing ring = new MasterKeyRing(Map.of(1, OLD_KEY), 1, null, false);
        AesGcmCryptoService crypto = new AesGcmCryptoService(ring);
        AesGcmCryptoService.EncryptedSecret record = crypto.encrypt(SECRET);

        // 历史脏数据 key_version 为 null 时按当前版本处理
        assertEquals(SECRET, crypto.decrypt(record.cipherText(), record.iv(), null));
    }
}
