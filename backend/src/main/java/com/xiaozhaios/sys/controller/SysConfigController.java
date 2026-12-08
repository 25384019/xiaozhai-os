package com.xiaozhaios.sys.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.kernel.crypto.MasterKeyRing;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.sys.entity.SysAuditEvent;
import com.xiaozhaios.sys.mapper.SysAuditEventMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统配置读取与数据导出接口（AC-SYS-001 的两条子句）。
 *
 * <p>验收原文：「以测试令牌提交后，<b>读取配置</b>、日志和<b>普通数据导出</b>均不返回原值」。
 * 此前系统只有 {@code /sys/health} 与 {@code /sys/audit-events}，没有「读取配置」和
 * 「数据导出」入口，导致这两条子句无从验证。这里按最小可用补齐。</p>
 *
 * <p>安全要点：</p>
 * <ul>
 *   <li>{@code /config} 只回「是否已配置」与「掩码/计数」，**绝不回原值**
 *       （主密钥、密钥、口令一律只给「已设置/未设置」布尔 + 长度位数，不回明文）；</li>
 *   <li>{@code /export} 只导出**当前用户自己的**数据，且审计相关字段只给脱敏摘要
 *       （不含 password/token/密钥原文）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/sys")
public class SysConfigController {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private final SysAuditEventMapper auditEventMapper;

    /**
     * 主密钥环只用于判断「是否已显式配置」，绝不输出任何密钥原文。
     * S-1：使用内置默认值时 {@code masterKeyConfigured} 必须如实为 false。
     */
    private final MasterKeyRing masterKeyRing;

    private final long maxFileSizeBytes;

    private final long sessionTtlHours;

    private final String outboundAllowlist;

    public SysConfigController(SysAuditEventMapper auditEventMapper,
                               MasterKeyRing masterKeyRing,
                               @Value("${xiaozhai.storage.max-file-size-bytes:0}") long maxFileSizeBytes,
                               @Value("${xiaozhai.auth.session-ttl-hours:0}") long sessionTtlHours,
                               @Value("${xiaozhai.security.outbound.allowlist:}") String outboundAllowlist) {
        this.auditEventMapper = auditEventMapper;
        this.masterKeyRing = masterKeyRing;
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.sessionTtlHours = sessionTtlHours;
        this.outboundAllowlist = outboundAllowlist;
    }

    /**
     * 脱敏的配置读取：只暴露「开关/计数/是否设置」，不暴露任何密钥原值。
     * 这是 AC-SYS-001「读取配置不返回原值」的落地实现。
     */
    @GetMapping("/config")
    public Map<String, Object> config() {
        // 要求已认证（未登录会在此抛出 401），避免匿名探配置
        String ownerId = CurrentUserContext.requireUserId();

        boolean masterKeyConfigured = masterKeyRing.isConfigured();
        // 只报长度量级，不报任何字节内容；未显式配置（内置默认值）时不暴露长度
        Integer masterKeyLengthBucket = masterKeyConfigured
                ? masterKeyRing.currentKeyLengthBytes()
                        .map(length -> (length / 8) * 8)
                        .orElse(null)
                : null;

        Map<String, Object> security = new LinkedHashMap<>();
        security.put("masterKeyConfigured", masterKeyConfigured);
        // 如实标注当前密钥来源，避免「看起来配了其实用的是内置默认值」
        security.put("masterKeySource", masterKeyConfigured ? "EXTERNAL" : "BUILTIN_DEFAULT");
        security.put("masterKeyLengthBucket", masterKeyLengthBucket);
        security.put("keyVersion", masterKeyRing.currentVersion());
        security.put("keyVersionsAvailable", masterKeyRing.availableVersions());
        security.put("sessionTtlHours", sessionTtlHours);

        Map<String, Object> outbound = new LinkedHashMap<>();
        List<String> allow = new ArrayList<>();
        if (outboundAllowlist != null && !outboundAllowlist.isBlank()) {
            for (String entry : outboundAllowlist.split(",")) {
                if (entry != null && !entry.trim().isEmpty()) {
                    allow.add(entry.trim());
                }
            }
        }
        outbound.put("allowlistCount", allow.size());
        // 白名单主机名本身不是密钥，可以展示；但仍按「只读概览」的定位给出来
        outbound.put("allowlist", allow);

        Map<String, Object> storage = new LinkedHashMap<>();
        storage.put("maxFileSizeBytes", maxFileSizeBytes);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("viewer", Map.of("ownerId", ownerId));
        body.put("security", security);
        body.put("outbound", outbound);
        body.put("storage", storage);
        // 明确标注：本接口永不回传任何密钥原文
        body.put("secretsRedacted", true);
        return body;
    }

    /**
     * 普通数据导出（当前用户维度）：返回 JSON 附件，内容为本人审计事件摘要。
     *
     * <p>刻意**不导出**任何敏感原值：只给 action/decision/reasonCode 与时间戳，
     * 不含 sanitized_meta 之外的内容，且 sanitized_meta 本身在写入时已脱敏。</p>
     */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export() {
        String ownerId = CurrentUserContext.requireUserId();
        List<SysAuditEvent> rows = auditEventMapper.selectList(Wrappers.<SysAuditEvent>lambdaQuery()
                .eq(SysAuditEvent::getOwnerId, ownerId)
                .orderByDesc(SysAuditEvent::getCreatedAt));

        StringBuilder sb = new StringBuilder();
        sb.append("eventId,traceId,taskRunId,stepId,action,decision,reasonCode,createdAt\n");
        for (SysAuditEvent row : rows) {
            sb.append(csv(row.getEventId())).append(',')
                    .append(csv(row.getTraceId())).append(',')
                    .append(csv(row.getTaskRunId())).append(',')
                    .append(csv(row.getStepId())).append(',')
                    .append(csv(row.getAction())).append(',')
                    .append(csv(row.getDecision())).append(',')
                    .append(csv(row.getReasonCode())).append(',')
                    .append(csv(row.getCreatedAt() == null ? null
                            : row.getCreatedAt().atOffset(ZoneOffset.UTC).format(TS)))
                    .append('\n');
        }
        byte[] payload = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = "xiaozhaios-audit-export.csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(payload);
    }

    /** CSV 字段转义：含逗号/引号/换行时用双引号包裹，内部引号翻倍。 */
    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }
}