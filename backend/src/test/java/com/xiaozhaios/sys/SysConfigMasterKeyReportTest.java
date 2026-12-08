package com.xiaozhaios.sys;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.crypto.MasterKeyRing;
import com.xiaozhaios.kernel.security.CurrentUser;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.sys.controller.SysConfigController;
import com.xiaozhaios.sys.mapper.SysAuditEventMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * S-1：/sys/config 必须如实报告主密钥是否已显式配置，且绝不回传密钥原文。
 */
class SysConfigMasterKeyReportTest {

    private static final String STRONG_KEY = "external-master-key-0123456789-abcdef"; // 35 字节

    private final SysAuditEventMapper auditEventMapper = mock(SysAuditEventMapper.class);

    @BeforeEach
    void setUp() {
        CurrentUserContext.set(new CurrentUser("usr_test", "tester", "USER", "ses_test", "Asia/Shanghai"));
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
    }

    @Test
    void defaultMasterKeyIsReportedAsNotConfigured() throws Exception {
        MasterKeyRing ring = new MasterKeyRing(Map.of(), 1, MasterKeyRing.DEV_DEFAULT_KEY, false);
        SysConfigController controller = controller(ring);

        Map<String, Object> body = controller.config();
        @SuppressWarnings("unchecked")
        Map<String, Object> security = (Map<String, Object>) body.get("security");

        assertEquals(false, security.get("masterKeyConfigured"), "S-1：默认密钥时必须是 false");
        assertEquals("BUILTIN_DEFAULT", security.get("masterKeySource"));
        assertNull(security.get("masterKeyLengthBucket"), "未显式配置时不暴露长度");
        assertEquals(1, security.get("keyVersion"));
        assertEquals(true, body.get("secretsRedacted"));

        String json = new ObjectMapper().writeValueAsString(body);
        assertFalse(json.contains(MasterKeyRing.DEV_DEFAULT_KEY), "不得回传密钥原文");
    }

    @Test
    void externalMasterKeyIsReportedAsConfiguredWithLengthBucketOnly() throws Exception {
        MasterKeyRing ring = new MasterKeyRing(Map.of(), 1, STRONG_KEY, false);
        SysConfigController controller = controller(ring);

        Map<String, Object> body = controller.config();
        @SuppressWarnings("unchecked")
        Map<String, Object> security = (Map<String, Object>) body.get("security");

        assertEquals(true, security.get("masterKeyConfigured"));
        assertEquals("EXTERNAL", security.get("masterKeySource"));
        assertEquals((STRONG_KEY.length() / 8) * 8, security.get("masterKeyLengthBucket"));

        String json = new ObjectMapper().writeValueAsString(body);
        assertFalse(json.contains(STRONG_KEY), "不得回传密钥原文");
    }

    @Test
    void keyRingVersionsAreExposedWithoutAnyKeyMaterial() throws Exception {
        MasterKeyRing ring = new MasterKeyRing(
                Map.of(1, "historical-key-0123456789-abcdefgh", 2, STRONG_KEY), 2, null, false);
        SysConfigController controller = controller(ring);

        Map<String, Object> body = controller.config();
        @SuppressWarnings("unchecked")
        Map<String, Object> security = (Map<String, Object>) body.get("security");

        assertEquals(2, security.get("keyVersion"));
        assertTrue(security.get("keyVersionsAvailable").toString().contains("1"));
        assertTrue(security.get("keyVersionsAvailable").toString().contains("2"));
        String json = new ObjectMapper().writeValueAsString(body);
        assertFalse(json.contains(STRONG_KEY));
        assertFalse(json.contains("historical-key"));
    }

    private SysConfigController controller(MasterKeyRing ring) {
        return new SysConfigController(auditEventMapper, ring, 52428800L, 168L, "");
    }
}
