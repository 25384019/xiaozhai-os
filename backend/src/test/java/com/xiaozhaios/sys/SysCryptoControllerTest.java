package com.xiaozhaios.sys;

import com.xiaozhaios.kernel.crypto.MasterKeyRing;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUser;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.provider.service.SecretVaultService;
import com.xiaozhaios.sys.controller.SysCryptoController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 重加密通路的 HTTP 入口测试：管理员闸门、单条 owner 约束、响应不含密钥。
 */
class SysCryptoControllerTest {

    private static final String STRONG_KEY = "external-master-key-0123456789-abcdef";
    private static final String OLD_KEY = "historical-key-0123456789-abcdefgh";

    private final MasterKeyRing ring = new MasterKeyRing(
            Map.of(1, OLD_KEY, 2, STRONG_KEY), 2, null, false);
    private final SecretVaultService secretVaultService = mock(SecretVaultService.class);

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
    }

    @Test
    void keyringStatusRequiresAuthentication() {
        CurrentUserContext.clear();
        SysCryptoController controller = new SysCryptoController(ring, secretVaultService);
        assertThrows(BizException.class, controller::keyring);
    }

    @Test
    void keyringStatusOnlyExposesVersionMetadata() {
        CurrentUserContext.set(user("usr_1", "USER"));
        SysCryptoController controller = new SysCryptoController(ring, secretVaultService);

        Map<String, Object> body = controller.keyring();

        assertEquals(true, body.get("configured"));
        assertEquals("EXTERNAL", body.get("source"));
        assertEquals(2, body.get("currentVersion"));
        assertEquals(java.util.Set.of(1, 2), body.get("availableVersions"));
        assertFalse(body.toString().contains(STRONG_KEY));
        assertFalse(body.toString().contains(OLD_KEY));
    }

    @Test
    void fullMigrationIsForbiddenForNonAdmin() {
        CurrentUserContext.set(user("usr_1", "USER"));
        SysCryptoController controller = new SysCryptoController(ring, secretVaultService);

        BizException ex = assertThrows(BizException.class, () -> controller.migrate(null));
        assertEquals(ErrorCode.FORBIDDEN, ex.getErrorCode());
        verify(secretVaultService, never()).reEncryptAll();
    }

    @Test
    void singleMigrationIsOwnerScopedForAnyUser() {
        CurrentUserContext.set(user("usr_1", "USER"));
        when(secretVaultService.reEncrypt("usr_1", "sec_a"))
                .thenReturn(new SecretVaultService.RekeyOutcome("sec_a", true, 1, 2, false, null));
        SysCryptoController controller = new SysCryptoController(ring, secretVaultService);

        Map<String, Object> body = controller.migrate(Map.of("secretRefId", "sec_a"));

        assertEquals("SINGLE", body.get("scope"));
        assertEquals(1, body.get("migrated"));
        verify(secretVaultService).reEncrypt("usr_1", "sec_a");
        verify(secretVaultService, never()).reEncryptAll();
    }

    @Test
    void adminCanRunFullMigrationAndSummaryIsReported() {
        CurrentUserContext.set(user("usr_admin", "ADMIN"));
        when(secretVaultService.reEncryptAll())
                .thenReturn(new SecretVaultService.RekeySummary(5, 3, 2, 0, List.of()));
        SysCryptoController controller = new SysCryptoController(ring, secretVaultService);

        Map<String, Object> body = controller.migrate(null);

        assertEquals("ALL", body.get("scope"));
        assertEquals(5, body.get("scanned"));
        assertEquals(3, body.get("migrated"));
        assertEquals(2, body.get("skipped"));
        assertEquals(0, body.get("failed"));
        assertEquals("[]", body.get("failures").toString());
    }

    private static CurrentUser user(String userId, String role) {
        return new CurrentUser(userId, "tester", role, "ses_test", "Asia/Shanghai");
    }
}
