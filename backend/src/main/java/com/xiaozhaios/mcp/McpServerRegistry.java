package com.xiaozhaios.mcp;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP 服务端配置注册表：<b>配置文件冷启动 + 运行期进程内增改</b>。
 *
 * <p>为什么是进程内而不是落库：本模块禁止改 {@code sql/schema.sql}，
 * 新建 MCP 服务端表必须先经 schema 唯一写手批准。P0 阶段因此采取
 * "配置驱动 + 运行期内存覆盖"的折中，并在代码与文档中写明：
 * <b>重启后回到配置文件定义</b>，避免让调用方误以为这是持久化配置。</p>
 *
 * <p>线程安全：{@link ConcurrentHashMap}，写操作为"整体替换单个 value"，
 * 无需额外锁。</p>
 */
@Component
public class McpServerRegistry {

    private final McpProperties properties;
    /** serverId -> 配置；启动时由 properties 填充，运行期可覆盖。 */
    private final Map<String, McpServerConfig> servers = new ConcurrentHashMap<>();

    public McpServerRegistry(McpProperties properties) {
        this.properties = properties;
        loadFromProperties();
    }

    /** 从 {@code xiaozhai.mcp.servers[*]} 装载；非法配置项只跳过并保留其它项，不让应用起不来。 */
    public final void loadFromProperties() {
        servers.clear();
        List<McpProperties.Server> configured = properties.getServers();
        if (configured == null) {
            return;
        }
        for (McpProperties.Server item : configured) {
            if (item == null || item.getServerId() == null || item.getServerId().isBlank()) {
                continue;
            }
            try {
                servers.put(item.getServerId().trim(), new McpServerConfig(
                        item.getServerId().trim(),
                        item.getName() == null ? item.getServerId().trim() : item.getName().trim(),
                        item.getUrl(),
                        item.getSecretRefId(),
                        McpTransport.parse(item.getTransport()),
                        item.isEnabled(),
                        item.getTimeoutMs()));
            } catch (RuntimeException ex) {
                // 配置项非法（例如 transport=STDIO）不应阻止应用启动，但要留痕
                org.slf4j.LoggerFactory.getLogger(McpServerRegistry.class)
                        .warn("跳过非法 MCP 服务配置 serverId={}: {}", item.getServerId(), ex.getMessage());
            }
        }
    }

    public List<McpServerConfig> list() {
        return new ArrayList<>(servers.values());
    }

    public Optional<McpServerConfig> find(String serverId) {
        return serverId == null ? Optional.empty() : Optional.ofNullable(servers.get(serverId.trim()));
    }

    /** 注册或替换（运行期）。 */
    public McpServerConfig upsert(McpServerConfig config) {
        servers.put(config.serverId(), config);
        return config;
    }

    /** 切换启停；服务不存在返回 empty。 */
    public Optional<McpServerConfig> setEnabled(String serverId, boolean enabled) {
        McpServerConfig existing = servers.get(serverId == null ? "" : serverId.trim());
        if (existing == null) {
            return Optional.empty();
        }
        McpServerConfig updated = existing.withEnabled(enabled);
        servers.put(existing.serverId(), updated);
        return Optional.of(updated);
    }

    /** 总开关（{@code xiaozhai.mcp.enabled}，默认 false）。 */
    public boolean globallyEnabled() {
        return properties.isEnabled();
    }

    /** 供诊断输出：只给"是否配置密钥"，绝不给任何密钥内容。 */
    public Map<String, Object> describe(McpServerConfig config) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("serverId", config.serverId());
        view.put("name", config.name());
        view.put("url", config.url());
        view.put("transport", config.transport().name());
        view.put("transportSupported", config.transport().supported());
        view.put("enabled", config.enabled());
        view.put("timeoutMs", config.timeoutMs());
        // 只暴露"有没有密钥引用"，不暴露 refId 本身以外的东西，更不暴露明文
        view.put("secretConfigured", config.hasSecret());
        return view;
    }
}