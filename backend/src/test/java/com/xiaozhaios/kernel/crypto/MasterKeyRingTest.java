package com.xiaozhaios.kernel.crypto;

import com.xiaozhaios.kernel.config.XiaoZhaiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 主密钥环单测：S-1（默认值识别 + 生产 fail-fast）与 H-1（多版本选键）的核心行为。
 */
class MasterKeyRingTest {

    private static final String STRONG_KEY_1 = "test-master-key-v1-0123456789abcdef";  // 36 字节
    private static final String STRONG_KEY_2 = "test-master-key-v2-0123456789abcdef";  // 36 字节

    @Test
    void configDefaultKeyMatchesKernelConstant() {
        // 防止 application.yml / XiaoZhaiProperties 与密钥环的默认值常量漂移
        assertEquals(MasterKeyRing.DEV_DEFAULT_KEY,
                new XiaoZhaiProperties().getSecurity().getMasterKey());
    }

    @Test
    void builtInDefaultKeyIsReportedAsUnconfiguredButStillUsableInNonProduction() {
        MasterKeyRing ring = new MasterKeyRing(Map.of(), 1, MasterKeyRing.DEV_DEFAULT_KEY, false);

        assertFalse(ring.isConfigured(), "内置默认值必须被判定为未显式配置");
        assertTrue(ring.isUsingDefaultKey());
        assertEquals(1, ring.currentVersion());
        assertTrue(ring.currentKeyLengthBytes().orElse(0) >= MasterKeyRing.MIN_KEY_BYTES);
        // 非生产仍可用（不会抛异常），但后续 /sys/config 会如实报 false
        assertEquals("sk-test-1234567890", decryptWith(ring, encryptWith(ring)));
    }

    @Test
    void productionProfileRejectsBuiltInDefaultKey() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new MasterKeyRing(Map.of(), 1, MasterKeyRing.DEV_DEFAULT_KEY, true));
        assertTrue(ex.getMessage().contains("生产环境禁止使用内置默认主密钥"), ex.getMessage());
    }

    @Test
    void productionProfileRejectsShortKey() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new MasterKeyRing(Map.of(), 1, "too-short-key", true));
        assertTrue(ex.getMessage().contains("长度不足"), ex.getMessage());
    }

    @Test
    void productionProfileAcceptsStrongExternalKey() {
        MasterKeyRing ring = new MasterKeyRing(Map.of(), 1, STRONG_KEY_1, true);
        assertTrue(ring.isConfigured());
        assertFalse(ring.isUsingDefaultKey());
    }

    @Test
    void productionProfileAllowsHistoricalWeakKeySoRotationCanProceed() {
        // 当前 v2 是强密钥；v1 是历史默认值/短密钥，只用于解密旧密文 → 不应阻塞启动
        MasterKeyRing ring = new MasterKeyRing(
                Map.of(1, MasterKeyRing.DEV_DEFAULT_KEY, 2, STRONG_KEY_2), 2, null, true);

        assertTrue(ring.isConfigured());
        assertTrue(ring.isUsingDefaultKey(), "历史默认值必须被标记出来以便运维迁移");
        assertEquals(java.util.Set.of(1, 2), ring.availableVersions());
    }

    @Test
    void nonProductionWarnsButAllowsShortKey() {
        // 非生产不 fail-fast（只 WARN），保证本地开发不被卡死
        MasterKeyRing ring = new MasterKeyRing(Map.of(), 1, "short-key", false);
        assertTrue(ring.isConfigured());
        assertEquals("short-key".length(), ring.currentKeyLengthBytes().orElseThrow());
    }

    @Test
    void versionedRingSelectsKeyByVersion() {
        MasterKeyRing ring = new MasterKeyRing(
                Map.of(1, STRONG_KEY_1, 2, STRONG_KEY_2), 2, MasterKeyRing.DEV_DEFAULT_KEY, false);

        assertEquals(2, ring.currentVersion());
        assertEquals(java.util.Set.of(1, 2), ring.availableVersions());
        assertTrue(ring.hasVersion(1));
        assertTrue(ring.hasVersion(2));
        assertFalse(ring.hasVersion(3));
        // 不同版本必须派生出不同密钥，否则轮换没有意义
        assertNotEquals(ring.keyFor(1), ring.keyFor(2));
        assertEquals(ring.keyFor(2), ring.currentKey());
    }

    @Test
    void nullOrZeroVersionFallsBackToCurrentVersion() {
        MasterKeyRing ring = new MasterKeyRing(
                Map.of(1, STRONG_KEY_1, 2, STRONG_KEY_2), 2, null, false);
        assertEquals(ring.currentKey(), ring.keyFor(null));
        assertEquals(ring.currentKey(), ring.keyFor(0));
    }

    @Test
    void unknownVersionFailsExplicitlyAndNeverSilentlyUsesCurrentKey() {
        MasterKeyRing ring = new MasterKeyRing(
                Map.of(1, STRONG_KEY_1, 2, STRONG_KEY_2), 2, null, false);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> ring.keyFor(9));
        assertTrue(ex.getMessage().contains("不存在版本 v9"), ex.getMessage());
    }

    @Test
    void versionedKeysMissingCurrentVersionAndNoFallbackFailsFast() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new MasterKeyRing(Map.of(1, STRONG_KEY_1), 3, MasterKeyRing.DEV_DEFAULT_KEY, false));
        assertTrue(ex.getMessage().contains("APP_MASTER_KEY_VERSION=3"), ex.getMessage());
    }

    @Test
    void versionedKeysWinOverExternalSingleKeyForHistoricalVersions() {
        // 过渡场景：配置了 V1 历史密钥 + APP_MASTER_KEY 作为当前版本
        MasterKeyRing ring = new MasterKeyRing(Map.of(1, STRONG_KEY_1), 2, STRONG_KEY_2, false);
        assertEquals(java.util.Set.of(1, 2), ring.availableVersions());
        assertNotEquals(ring.keyFor(1), ring.keyFor(2));
        assertTrue(ring.isConfigured());
    }

    @Test
    void environmentVersionedVariablesAreDiscovered() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("APP_MASTER_KEY_V1", STRONG_KEY_1)
                .withProperty("APP_MASTER_KEY_V2", STRONG_KEY_2);
        XiaoZhaiProperties properties = new XiaoZhaiProperties();
        properties.getSecurity().setKeyVersion(2);

        MasterKeyRing ring = new MasterKeyRing(properties, environment);

        assertEquals(2, ring.currentVersion());
        assertEquals(java.util.Set.of(1, 2), ring.availableVersions());
        assertTrue(ring.isConfigured());
    }

    @Test
    void environmentSingleKeyKeepsLegacySingleKeyBehavior() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("APP_MASTER_KEY", STRONG_KEY_1);
        XiaoZhaiProperties properties = new XiaoZhaiProperties();
        properties.getSecurity().setMasterKey(STRONG_KEY_1);

        MasterKeyRing ring = new MasterKeyRing(properties, environment);

        assertEquals(1, ring.availableVersions().size());
        assertEquals(1, ring.currentVersion());
        assertTrue(ring.isConfigured());
    }

    private static AesGcmCryptoService.EncryptedSecret encryptWith(MasterKeyRing ring) {
        return new AesGcmCryptoService(ring).encrypt("sk-test-1234567890");
    }

    private static String decryptWith(MasterKeyRing ring, AesGcmCryptoService.EncryptedSecret secret) {
        return new AesGcmCryptoService(ring)
                .decrypt(secret.cipherText(), secret.iv(), secret.keyVersion());
    }
}
