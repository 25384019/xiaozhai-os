package com.xiaozhaios.provider.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.OutboundUrlValidator;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.dto.PageResult;
import com.xiaozhaios.provider.dto.ProviderConfigView;
import com.xiaozhaios.provider.dto.ProviderCreateRequest;
import com.xiaozhaios.provider.dto.ProviderPatchRequest;
import com.xiaozhaios.provider.dto.ProviderProbeView;
import com.xiaozhaios.provider.dto.ProbeCapabilities;
import com.xiaozhaios.provider.entity.AiProviderConfig;
import com.xiaozhaios.provider.mapper.AiProviderConfigMapper;
import com.xiaozhaios.provider.spi.AiModelClient;
import com.xiaozhaios.provider.spi.DeterministicMockProvider;
import com.xiaozhaios.provider.spi.OpenAiCompatibleProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 模型供应商配置服务：CRUD、连通性探测、以及运行时 SPI 端点解析。
 *
 * <p>安全要点：
 * <ul>
 *   <li>真实供应商 {@code baseUrl} 保存前必须通过 {@link OutboundUrlValidator}（阻断回环/内网/元数据地址）；</li>
 *   <li>密钥经 {@link SecretVaultService} 加密后写入 {@code sys_secret_vault}，配置表只存 {@code secret_ref_id}；</li>
 *   <li>所有读写都按 {@code owner_id} 隔离，越权统一 404 隐身。</li>
 * </ul>
 */
@Service
public class ProviderService {

    public static final String MOCK_BASE_URL = "mock://deterministic";
    public static final String MOCK_DEFAULT_MODEL = "mock-xiaozhai-v1";

    private static final String STATUS_UNVERIFIED = "UNVERIFIED";
    private static final String STATUS_AVAILABLE = "AVAILABLE";
    private static final String STATUS_DISABLED = "DISABLED";

    private final AiProviderConfigMapper configMapper;
    private final SecretVaultService secretVaultService;
    private final ModelUsageService modelUsageService;
    private final OutboundUrlValidator urlValidator;
    private final DeterministicMockProvider mockProvider;
    private final OpenAiCompatibleProvider openAiCompatibleProvider;

    public ProviderService(AiProviderConfigMapper configMapper,
                           SecretVaultService secretVaultService,
                           ModelUsageService modelUsageService,
                           OutboundUrlValidator urlValidator,
                           DeterministicMockProvider mockProvider,
                           OpenAiCompatibleProvider openAiCompatibleProvider) {
        this.configMapper = configMapper;
        this.secretVaultService = secretVaultService;
        this.modelUsageService = modelUsageService;
        this.urlValidator = urlValidator;
        this.mockProvider = mockProvider;
        this.openAiCompatibleProvider = openAiCompatibleProvider;
    }

    /** 列表：仅回显掩码密钥，绝不下发明文。 */
    public PageResult<ProviderConfigView> list(String ownerId) {
        List<AiProviderConfig> rows = configMapper.selectList(new LambdaQueryWrapper<AiProviderConfig>()
                .eq(AiProviderConfig::getOwnerId, ownerId)
                .orderByAsc(AiProviderConfig::getCreatedAt));
        List<ProviderConfigView> items = new ArrayList<>(rows.size());
        for (AiProviderConfig row : rows) {
            items.add(toView(row));
        }
        return PageResult.single(items);
    }

    /** 创建供应商配置（Mock 可不带密钥；真实供应商必须带 apiKey）。 */
    @Transactional
    public ProviderConfigView create(String ownerId, ProviderCreateRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String name = requireText(request.name(), "name", 128);
        String defaultModel = requireText(request.defaultModel(), "defaultModel", 128);
        boolean isMock = Boolean.TRUE.equals(request.isMock());

        AiProviderConfig config = new AiProviderConfig();
        config.setProviderId(IdGenerator.nextId("prv_"));
        config.setOwnerId(ownerId);
        config.setName(name);
        config.setDefaultModel(defaultModel);
        config.setIsMock(isMock);

        if (isMock) {
            // Mock 供应商不发起任何出站请求：baseUrl 固定为 mock:// 协议标识，无需 SSRF 校验。
            config.setBaseUrl(MOCK_BASE_URL);
            config.setCapabilities(defaultMockCapabilities());
            config.setStatus(STATUS_AVAILABLE);
        } else {
            String rawBaseUrl = requireText(request.baseUrl(), "baseUrl", 512);
            URI normalized = urlValidator.validateAndNormalize(rawBaseUrl);
            config.setBaseUrl(normalized.toString());
            config.setCapabilities(defaultUnknownCapabilities());
            config.setStatus(STATUS_UNVERIFIED);
            if (request.apiKey() == null || request.apiKey().isBlank()) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "真实供应商必须提供 apiKey");
            }
            config.setSecretRefId(secretVaultService.storeProviderKey(ownerId, request.apiKey()));
        }

        LocalDateTime now = utcNow();
        config.setCreatedAt(now);
        config.setUpdatedAt(now);
        configMapper.insert(config);
        return toView(config);
    }

    /** 编辑供应商配置：未重填 apiKey 则保留原密文凭据；enabled=false 等价于停用。 */
    @Transactional
    public ProviderConfigView patch(String ownerId, String providerId, ProviderPatchRequest request) {
        AiProviderConfig config = requireOwned(ownerId, providerId);
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        boolean mock = Boolean.TRUE.equals(config.getIsMock());

        if (request.name() != null) {
            config.setName(requireText(request.name(), "name", 128));
        }
        if (request.defaultModel() != null) {
            config.setDefaultModel(requireText(request.defaultModel(), "defaultModel", 128));
        }
        if (request.baseUrl() != null && !mock) {
            config.setBaseUrl(urlValidator.validateAndNormalize(requireText(request.baseUrl(), "baseUrl", 512)).toString());
            config.setStatus(STATUS_UNVERIFIED);
        }
        if (request.apiKey() != null && !request.apiKey().isBlank()) {
            if (mock) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "Mock 供应商无需配置密钥");
            }
            String oldSecretRef = config.getSecretRefId();
            config.setSecretRefId(secretVaultService.storeProviderKey(ownerId, request.apiKey()));
            config.setStatus(STATUS_UNVERIFIED);
            secretVaultService.revoke(ownerId, oldSecretRef);
        }
        if (request.enabled() != null) {
            config.setStatus(Boolean.TRUE.equals(request.enabled()) ? STATUS_UNVERIFIED : STATUS_DISABLED);
        }
        config.setUpdatedAt(utcNow());
        configMapper.updateById(config);
        return toView(config);
    }

    /** 停用并撤销凭据（204，历史快照保留）。 */
    @Transactional
    public void delete(String ownerId, String providerId) {
        AiProviderConfig config = requireOwned(ownerId, providerId);
        config.setStatus(STATUS_DISABLED);
        config.setUpdatedAt(utcNow());
        configMapper.updateById(config);
        secretVaultService.revoke(ownerId, config.getSecretRefId());
    }

    /** 最小连通性探测：按 is_mock 选择 Mock / OpenAI 兼容适配器，并回写能力快照。 */
    @Transactional
    public ProviderProbeView probe(String ownerId, String providerId) {
        AiProviderConfig config = requireOwned(ownerId, providerId);
        AiModelClient client = Boolean.TRUE.equals(config.getIsMock()) ? mockProvider : openAiCompatibleProvider;
        String apiKey = config.getSecretRefId() != null
                ? secretVaultService.loadPlaintext(ownerId, config.getSecretRefId())
                : null;
        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                config.getProviderId(),
                config.getName(),
                config.getBaseUrl(),
                apiKey,
                config.getDefaultModel(),
                Boolean.TRUE.equals(config.getIsMock()));

        AiModelClient.ProbeResult result = client.probe(endpoint);
        String persistedStatus = mapProbeStatusToProviderStatus(result.status());

        Map<String, String> caps = new LinkedHashMap<>();
        if (result.capabilities() != null) {
            caps.putAll(result.capabilities());
        }
        for (String key : List.of("streaming", "tools", "vision")) {
            caps.putIfAbsent(key, "UNKNOWN");
        }
        config.setStatus(persistedStatus);
        config.setCapabilities(caps);
        config.setLastProbedAt(utcNow());
        config.setUpdatedAt(utcNow());
        configMapper.updateById(config);

        // 探测同样是一次模型侧调用，落 ai_model_usage 便于统计连通性耗时
        modelUsageService.record(ownerId, config.getProviderId(), config.getDefaultModel(),
                null, null, false, result.latencyMs(), result.latencyMs(), "probe", null, null);

        return new ProviderProbeView(result.status(), result.latencyMs(), ProbeCapabilities.from(caps));
    }

    /**
     * 解析运行时供应商端点：providerId 为空时取该用户最早创建的一条配置；
     * 一条都没有时自动补一条默认 Mock 供应商，保证「零配置也能演示对话」。
     */
    public ResolvedProvider resolve(String ownerId, String providerId) {
        AiProviderConfig config = providerId != null && !providerId.isBlank()
                ? requireOwned(ownerId, providerId)
                : findFirstOrCreateDefaultMock(ownerId);
        if (STATUS_DISABLED.equals(config.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "该模型供应商已停用，请先在供应商页启用");
        }
        String apiKey = config.getSecretRefId() != null
                ? secretVaultService.loadPlaintext(ownerId, config.getSecretRefId())
                : null;
        boolean mock = Boolean.TRUE.equals(config.getIsMock());
        AiModelClient client = mock ? mockProvider : openAiCompatibleProvider;
        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                config.getProviderId(),
                config.getName(),
                config.getBaseUrl(),
                apiKey,
                config.getDefaultModel(),
                mock);
        return new ResolvedProvider(config, client, endpoint);
    }

    /** 读取归属当前用户的配置，不存在或越权统一 404。 */
    public AiProviderConfig requireOwned(String ownerId, String providerId) {
        if (providerId == null || providerId.isBlank()) {
            throw BizException.notFoundOrUnauthorized();
        }
        AiProviderConfig config = configMapper.selectOne(new LambdaQueryWrapper<AiProviderConfig>()
                .eq(AiProviderConfig::getProviderId, providerId)
                .eq(AiProviderConfig::getOwnerId, ownerId));
        if (config == null) {
            throw BizException.notFoundOrUnauthorized();
        }
        return config;
    }

    public ProviderConfigView toView(AiProviderConfig config) {
        String maskedKey;
        if (config.getSecretRefId() != null) {
            maskedKey = secretVaultService.maskedDisplay(config.getOwnerId(), config.getSecretRefId());
        } else {
            maskedKey = Boolean.TRUE.equals(config.getIsMock()) ? "MOCK_NO_KEY" : "***";
        }
        return new ProviderConfigView(
                config.getProviderId(),
                config.getName(),
                config.getBaseUrl(),
                maskedKey,
                config.getDefaultModel(),
                config.getIsMock(),
                config.getStatus());
    }

    /**
     * 选一个「可用」的默认供应商：优先 AVAILABLE，其次非 DISABLED，都没有才新建 Mock。
     *
     * <p>缺陷修复（P0 补全阶段的回归验证发现）：原实现只取
     * {@code ORDER BY created_at ASC LIMIT 1}——即「最早创建的那一条」，
     * <b>完全不看状态</b>。用户一旦新建过供应商（哪怕随后停用/删除），
     * 默认选择就可能落到一条 DISABLED 记录上，导致「零配置直接对话」
     * 反而报 409「该模型供应商已停用」，把整条 QA 主线卡死。
     *
     * <p>现在的优先级：
     * <ol>
     *   <li>最早的 AVAILABLE 供应商（用户显式启用过的优先）；</li>
     *   <li>若没有 AVAILABLE，取最早的非 DISABLED（如 UNVERIFIED，允许尝试）；</li>
     *   <li>全都不可用 → 新建一条 Mock，保证演示链路始终可走通。</li>
     * </ol>
     */
    private AiProviderConfig findFirstOrCreateDefaultMock(String ownerId) {
        AiProviderConfig available = configMapper.selectOne(new LambdaQueryWrapper<AiProviderConfig>()
                .eq(AiProviderConfig::getOwnerId, ownerId)
                .eq(AiProviderConfig::getStatus, STATUS_AVAILABLE)
                .orderByAsc(AiProviderConfig::getCreatedAt)
                .last("LIMIT 1"));
        if (available != null) {
            return available;
        }
        AiProviderConfig usable = configMapper.selectOne(new LambdaQueryWrapper<AiProviderConfig>()
                .eq(AiProviderConfig::getOwnerId, ownerId)
                .ne(AiProviderConfig::getStatus, STATUS_DISABLED)
                .orderByAsc(AiProviderConfig::getCreatedAt)
                .last("LIMIT 1"));
        if (usable != null) {
            return usable;
        }
        AiProviderConfig config = new AiProviderConfig();
        config.setProviderId(IdGenerator.nextId("prv_"));
        config.setOwnerId(ownerId);
        config.setName("Deterministic Mock Provider");
        config.setBaseUrl(MOCK_BASE_URL);
        config.setDefaultModel(MOCK_DEFAULT_MODEL);
        config.setIsMock(true);
        config.setCapabilities(defaultMockCapabilities());
        config.setStatus(STATUS_AVAILABLE);
        LocalDateTime now = utcNow();
        config.setCreatedAt(now);
        config.setUpdatedAt(now);
        configMapper.insert(config);
        return config;
    }

    private static Map<String, String> defaultMockCapabilities() {
        Map<String, String> caps = new LinkedHashMap<>();
        caps.put("streaming", "VERIFIED");
        caps.put("tools", "VERIFIED");
        caps.put("vision", "UNSUPPORTED");
        return caps;
    }

    private static Map<String, String> defaultUnknownCapabilities() {
        Map<String, String> caps = new LinkedHashMap<>();
        caps.put("streaming", "UNKNOWN");
        caps.put("tools", "UNKNOWN");
        caps.put("vision", "UNKNOWN");
        return caps;
    }

    private static String mapProbeStatusToProviderStatus(String probeStatus) {
        if (probeStatus == null) {
            return STATUS_UNVERIFIED;
        }
        return switch (probeStatus.toUpperCase(Locale.ROOT)) {
            case "AVAILABLE" -> STATUS_AVAILABLE;
            case "AUTH_FAILED" -> "AUTH_FAILED";
            case "RATE_LIMITED" -> "RATE_LIMITED";
            default -> STATUS_UNVERIFIED;
        };
    }

    private static String requireText(String value, String field, int maxLen) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, field + " 长度不能超过 " + maxLen);
        }
        return trimmed;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /** 供应商配置 + 选中的 SPI 客户端 + 已解密的端点。 */
    public record ResolvedProvider(
            AiProviderConfig config,
            AiModelClient client,
            AiModelClient.ProviderEndpoint endpoint
    ) {
        public boolean mock() {
            return Boolean.TRUE.equals(config.getIsMock());
        }
    }
}
