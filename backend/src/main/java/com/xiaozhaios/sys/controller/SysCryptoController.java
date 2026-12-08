package com.xiaozhaios.sys.controller;

import com.xiaozhaios.kernel.crypto.MasterKeyRing;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUser;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.provider.service.SecretVaultService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 主密钥环状态查询与重加密（migrate）入口（S-1/H-1 修复的运维通路）。
 *
 * <p>安全约束：</p>
 * <ul>
 *   <li>只返回版本号、是否已显式配置等元信息，<b>永不返回密钥原文或密文</b>；</li>
 *   <li>全量重加密会改动所有人的凭据记录，仅管理员可执行；</li>
 *   <li>单条重加密只能作用于调用者自己名下的密钥引用（越权统一 404）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/sys/crypto")
public class SysCryptoController {

    private final MasterKeyRing masterKeyRing;
    private final SecretVaultService secretVaultService;

    public SysCryptoController(MasterKeyRing masterKeyRing, SecretVaultService secretVaultService) {
        this.masterKeyRing = masterKeyRing;
        this.secretVaultService = secretVaultService;
    }

    /**
     * 密钥环状态：只给版本与配置元信息，前端/运维可据此判断是否需要轮换。
     */
    @GetMapping("/keyring")
    public Map<String, Object> keyring() {
        CurrentUserContext.requireUserId();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("configured", masterKeyRing.isConfigured());
        body.put("source", masterKeyRing.isConfigured() ? "EXTERNAL" : "BUILTIN_DEFAULT");
        body.put("usingDefaultKey", masterKeyRing.isUsingDefaultKey());
        body.put("currentVersion", masterKeyRing.currentVersion());
        body.put("availableVersions", masterKeyRing.availableVersions());
        body.put("minKeyLengthBytes", MasterKeyRing.MIN_KEY_BYTES);
        body.put("secretsRedacted", true);
        return body;
    }

    /**
     * 重加密到当前版本。
     *
     * <p>请求体可选：{@code {"secretRefId":"sec_xxx"}} 只升级自己名下的一条；
     * 不传则全量升级（仅管理员）。幂等：已是当前版本的记录不会重复写库。</p>
     */
    @PostMapping("/migrate")
    public Map<String, Object> migrate(@RequestBody(required = false) Map<String, String> body) {
        CurrentUser currentUser = CurrentUserContext.require();
        String secretRefId = body == null ? null : body.get("secretRefId");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("currentVersion", masterKeyRing.currentVersion());

        if (secretRefId != null && !secretRefId.isBlank()) {
            SecretVaultService.RekeyOutcome outcome =
                    secretVaultService.reEncrypt(currentUser.userId(), secretRefId.trim());
            result.put("scope", "SINGLE");
            result.put("scanned", 1);
            result.put("migrated", outcome.migrated() ? 1 : 0);
            result.put("skipped", outcome.migrated() ? 0 : 1);
            result.put("failed", 0);
            result.put("secretRefId", outcome.secretRefId());
            result.put("fromVersion", outcome.fromVersion());
            result.put("toVersion", outcome.toVersion());
            return result;
        }

        if (!currentUser.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN, "全量重加密仅管理员可执行；请传 secretRefId 升级自己名下的密钥");
        }
        SecretVaultService.RekeySummary summary = secretVaultService.reEncryptAll();
        result.put("scope", "ALL");
        result.put("scanned", summary.scanned());
        result.put("migrated", summary.migrated());
        result.put("skipped", summary.skipped());
        result.put("failed", summary.failed());
        result.put("failures", summary.failures());
        return result;
    }
}
