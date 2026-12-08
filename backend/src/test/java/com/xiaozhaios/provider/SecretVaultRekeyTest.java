package com.xiaozhaios.provider;

import com.xiaozhaios.kernel.crypto.AesGcmCryptoService;
import com.xiaozhaios.kernel.crypto.MasterKeyRing;
import com.xiaozhaios.provider.entity.SecretVaultEntry;
import com.xiaozhaios.provider.mapper.SecretVaultMapper;
import com.xiaozhaios.provider.service.SecretVaultService;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * H-1 回归测试：SecretVaultService 读取密文记录的 key_version 解密，
 * 以及重加密（migrate）通路的幂等性与失败不丢数据。
 */
class SecretVaultRekeyTest {

    private static final String OWNER = "usr_owner_1";
    private static final String SECRET_REF = "sec_test_001";
    private static final String PLAINTEXT = "sk-ant-api03-abcdefghijklmnopqrstuvwxyz";
    private static final String OLD_KEY = "old-master-key-v1-0123456789abcdef";
    private static final String NEW_KEY = "new-master-key-v2-0123456789abcdef";

    private final AesGcmCryptoService oldCrypto = new AesGcmCryptoService(
            new MasterKeyRing(Map.of(1, OLD_KEY), 1, null, false));

    private final AesGcmCryptoService rotatedCrypto = new AesGcmCryptoService(
            new MasterKeyRing(Map.of(1, OLD_KEY, 2, NEW_KEY), 2, null, false));

    @Test
    void loadPlaintextUsesStoredKeyVersionAfterRotation() {
        SecretVaultEntry entry = oldVersionEntry();
        SecretVaultService service = serviceWith(entry, rotatedCrypto);

        // 轮换后当前版本是 v2，但记录是 v1：必须按记录版本解密成功
        assertEquals(PLAINTEXT, service.loadPlaintext(OWNER, SECRET_REF));
    }

    @Test
    void loadPlaintextFailsExplicitlyWhenOldVersionKeyIsMissing() {
        SecretVaultEntry entry = oldVersionEntry();
        SecretVaultService service = serviceWith(entry,
                new AesGcmCryptoService(new MasterKeyRing(Map.of(2, NEW_KEY), 2, null, false)));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.loadPlaintext(OWNER, SECRET_REF));
        assertTrue(ex.getMessage().contains("不存在版本 v1"), ex.getMessage());
    }

    @Test
    void reEncryptUpgradesRecordToCurrentVersionAndKeepsPlaintext() {
        SecretVaultEntry entry = oldVersionEntry();
        SecretVaultMapper mapper = mapperWith(entry);
        SecretVaultService service = new SecretVaultService(mapper, rotatedCrypto);

        SecretVaultService.RekeyOutcome outcome = service.reEncrypt(OWNER, SECRET_REF);

        assertTrue(outcome.migrated());
        assertEquals(1, outcome.fromVersion());
        assertEquals(2, outcome.toVersion());
        assertEquals(2, entry.getKeyVersion());
        assertEquals(PLAINTEXT, rotatedCrypto.decrypt(entry.getCipherText(), entry.getIv(), entry.getKeyVersion()));
        verify(mapper, times(1)).updateById(entry);
    }

    @Test
    void reEncryptIsIdempotent() {
        SecretVaultEntry entry = oldVersionEntry();
        SecretVaultMapper mapper = mapperWith(entry);
        SecretVaultService service = new SecretVaultService(mapper, rotatedCrypto);

        SecretVaultService.RekeyOutcome first = service.reEncrypt(OWNER, SECRET_REF);
        SecretVaultService.RekeyOutcome second = service.reEncrypt(OWNER, SECRET_REF);

        assertTrue(first.migrated());
        assertFalse(second.migrated(), "第二次调用必须跳过");
        assertEquals(2, second.fromVersion());
        assertEquals(2, entry.getKeyVersion());
        // 幂等：只发生过一次 UPDATE
        verify(mapper, times(1)).updateById(any(SecretVaultEntry.class));
    }

    @Test
    void reEncryptFailureKeepsOldCiphertextUntouched() {
        SecretVaultEntry entry = oldVersionEntry();
        byte[] corrupted = entry.getCipherText().clone();
        corrupted[0] ^= 0x5A; // 破坏 GCM tag/ciphertext
        entry.setCipherText(corrupted);
        byte[] originalCipher = entry.getCipherText().clone();
        byte[] originalIv = entry.getIv().clone();

        SecretVaultMapper mapper = mapperWith(entry);
        SecretVaultService service = new SecretVaultService(mapper, rotatedCrypto);

        assertThrows(IllegalStateException.class, () -> service.reEncrypt(OWNER, SECRET_REF));

        // 失败不得写库、不得改版本、不得改密文
        verify(mapper, never()).updateById(any(SecretVaultEntry.class));
        assertEquals(1, entry.getKeyVersion());
        assertArrayEquals(originalCipher, entry.getCipherText());
        assertArrayEquals(originalIv, entry.getIv());
    }

    @Test
    void reEncryptAllIsolatesFailuresAndReportsCounts() {
        SecretVaultEntry healthy = oldVersionEntry();

        SecretVaultEntry broken = oldVersionEntry();
        broken.setSecretRefId("sec_test_002");
        byte[] corrupted = broken.getCipherText().clone();
        corrupted[1] ^= 0x33;
        broken.setCipherText(corrupted);

        SecretVaultMapper mapper = mock(SecretVaultMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(healthy, broken));
        SecretVaultService service = new SecretVaultService(mapper, rotatedCrypto);

        SecretVaultService.RekeySummary summary = service.reEncryptAll();

        assertEquals(2, summary.scanned());
        assertEquals(1, summary.migrated());
        assertEquals(0, summary.skipped());
        assertEquals(1, summary.failed());
        assertTrue(summary.failures().get(0).failed());
        assertEquals("sec_test_002", summary.failures().get(0).secretRefId());
        assertEquals(2, healthy.getKeyVersion());
        assertEquals(1, broken.getKeyVersion(), "失败记录版本必须保持原样");
        verify(mapper, times(1)).updateById(any(SecretVaultEntry.class));
    }

    @Test
    void reEncryptAllSkipsRecordsAlreadyOnCurrentVersion() {
        SecretVaultEntry current = new SecretVaultEntry();
        AesGcmCryptoService.EncryptedSecret encrypted = rotatedCrypto.encrypt(PLAINTEXT);
        current.setSecretRefId(SECRET_REF);
        current.setOwnerId(OWNER);
        current.setCipherText(encrypted.cipherText());
        current.setIv(encrypted.iv());
        current.setKeyVersion(2);
        current.setMaskedDisplay(encrypted.maskedDisplay());
        current.setStatus("ACTIVE");

        SecretVaultMapper mapper = mock(SecretVaultMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(current));
        when(mapper.selectOne(any())).thenReturn(current);
        SecretVaultService service = new SecretVaultService(mapper, rotatedCrypto);

        SecretVaultService.RekeySummary summary = service.reEncryptAll();

        assertEquals(1, summary.skipped());
        assertEquals(0, summary.migrated());
        verify(mapper, never()).updateById(any(SecretVaultEntry.class));
        assertEquals(PLAINTEXT, service.loadPlaintext(OWNER, SECRET_REF));
    }

    private SecretVaultEntry oldVersionEntry() {
        AesGcmCryptoService.EncryptedSecret encrypted = oldCrypto.encrypt(PLAINTEXT);
        SecretVaultEntry entry = new SecretVaultEntry();
        entry.setSecretRefId(SECRET_REF);
        entry.setOwnerId(OWNER);
        entry.setPurpose("AI_PROVIDER_KEY");
        entry.setCipherText(encrypted.cipherText());
        entry.setIv(encrypted.iv());
        entry.setKeyVersion(encrypted.keyVersion());
        entry.setMaskedDisplay(encrypted.maskedDisplay());
        entry.setStatus("ACTIVE");
        entry.setCreatedAt(LocalDateTime.now());
        entry.setUpdatedAt(LocalDateTime.now());
        assertNotEquals(0, entry.getCipherText().length);
        return entry;
    }

    private SecretVaultService serviceWith(SecretVaultEntry entry, AesGcmCryptoService crypto) {
        return new SecretVaultService(mapperWith(entry), crypto);
    }

    private SecretVaultMapper mapperWith(SecretVaultEntry entry) {
        SecretVaultMapper mapper = mock(SecretVaultMapper.class);
        when(mapper.selectOne(any())).thenReturn(entry);
        return mapper;
    }
}
