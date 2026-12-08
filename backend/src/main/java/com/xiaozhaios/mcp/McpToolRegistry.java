package com.xiaozhaios.mcp;

import com.xiaozhaios.extension.spi.ToolVisibilityPort;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP 工具发现结果登记表（按 owner 隔离）。
 *
 * <p>解决的具体问题：{@code ext_tool_definition} 是<b>全局</b>表（无 owner 列），
 * 而 MCP 工具是某个用户自己接入的服务端发现的。若只按前缀过滤，A 接入的 MCP 工具
 * 就会出现在 B 的工具目录里——既是信息泄露，也可能诱导 B 去调用 A 的服务。
 * 因此这里按 owner 记录"我发现了哪些工具"，作为目录层与执行层的双重可见性依据。</p>
 *
 * <p>数据生命周期：进程内内存；重启后需重新发现（{@code POST /mcp/servers/{id}/discover}）。
 * Schema 本身已持久化在 {@code ext_tool_definition}，可见性丢失是"看不见"而不是"数据丢"，
 * 重新发现即可恢复，不会产生脏数据。</p>
 */
@Component
public class McpToolRegistry implements ToolVisibilityPort {

    /** ownerId -> (toolKey@version) */
    private final Map<String, Set<String>> visibleTools = new ConcurrentHashMap<>();

    /** ownerId -> 已发现的服务端 ID 集合（用于"我接入了哪些 MCP 服务"视图）。 */
    private final Map<String, Set<String>> discoveredServers = new ConcurrentHashMap<>();

    /** ownerId + serverId -> 工具描述清单（含 schema，供前端展示与调用前自查）。 */
    private final Map<String, List<McpToolDescriptor>> toolsByServer = new ConcurrentHashMap<>();

    /** 记录一次成功发现：整体替换该服务端在该用户下的工具集合。 */
    public void recordDiscovery(String ownerId, String serverId, List<McpToolDescriptor> tools) {
        if (ownerId == null || serverId == null) {
            return;
        }
        // 先移除该服务端旧条目，再放入新条目（避免已下线的工具残留可见）
        List<McpToolDescriptor> safeTools = tools == null ? List.of() : List.copyOf(tools);
        toolsByServer.put(cacheKey(ownerId, serverId), safeTools);

        Set<String> keys = visibleTools.computeIfAbsent(ownerId, k -> ConcurrentHashMap.newKeySet());
        String serverPrefix = "mcp." + serverId + ".";
        // 清除该 server 前缀下的旧键
        keys.removeIf(key -> key.startsWith(serverPrefix));
        for (McpToolDescriptor tool : safeTools) {
            keys.add(tool.toolKey() + "@" + versionMarker(tool));
        }

        Set<String> servers = discoveredServers.computeIfAbsent(ownerId, k -> ConcurrentHashMap.newKeySet());
        servers.add(serverId);
    }

    /**
     * 版本标记：MCP 工具没有独立版本号，这里统一用 {@link #SCHEMA_VERSION}。
     * 之所以不能直接用"发现时间"做版本，是因为那样每次重新发现都会产生新定义行，
     * 让 {@code uk_ext_tool_key_version} 快速膨胀。
     */
    public static final String SCHEMA_VERSION = "1.0.0";

    private static String versionMarker(McpToolDescriptor tool) {
        return SCHEMA_VERSION;
    }

    @Override
    public boolean visibleTo(String ownerId, String toolKey, String toolVersion) {
        if (ownerId == null || toolKey == null) {
            return false;
        }
        Set<String> keys = visibleTools.get(ownerId);
        if (keys == null) {
            return false;
        }
        String version = toolVersion == null || toolVersion.isBlank() ? SCHEMA_VERSION : toolVersion;
        return keys.contains(toolKey + "@" + version);
    }

    /** 该用户已发现的服务端 ID。 */
    public Set<String> discoveredServerIds(String ownerId) {
        Set<String> servers = discoveredServers.get(ownerId);
        return servers == null ? Set.of() : new LinkedHashSet<>(servers);
    }

    /** 该用户在某服务端下发现的工具描述（副本，防止外部改写）。 */
    public List<McpToolDescriptor> toolsOf(String ownerId, String serverId) {
        List<McpToolDescriptor> tools = toolsByServer.get(cacheKey(ownerId, serverId));
        return tools == null ? List.of() : new ArrayList<>(tools);
    }

    /**
     * 按 toolKey 找描述（执行期解析 serverId/name 用）。
     *
     * <p>只在<b>该用户自己发现过</b>的服务端里查，不遍历全局 map——
     * 否则 A 的工具描述可能被 B 查到（信息泄露），且遍历成本随用户数线性上升。</p>
     */
    public java.util.Optional<McpToolDescriptor> findByToolKey(String ownerId, String toolKey) {
        if (ownerId == null || toolKey == null) {
            return java.util.Optional.empty();
        }
        for (String serverId : discoveredServerIds(ownerId)) {
            for (McpToolDescriptor tool : toolsOf(ownerId, serverId)) {
                if (tool.toolKey().equals(toolKey)) {
                    return java.util.Optional.of(tool);
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** 仅供测试/排查：该用户可见工具键快照。 */
    public Set<String> snapshot(String ownerId) {
        Set<String> keys = visibleTools.get(ownerId);
        return keys == null ? Set.of() : new LinkedHashSet<>(keys);
    }

    /** 清理某用户全部发现记录（停用服务/退出时可选调用）。 */
    public void clearOwner(String ownerId) {
        visibleTools.remove(ownerId);
        discoveredServers.remove(ownerId);
        toolsByServer.keySet().removeIf(key -> key.startsWith(ownerId + "|"));
    }

    private static String cacheKey(String ownerId, String serverId) {
        return ownerId + "|" + serverId;
    }

    /** 供诊断输出。 */
    public Map<String, Object> describe(String ownerId) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("discoveredServers", discoveredServerIds(ownerId));
        view.put("visibleTools", snapshot(ownerId));
        return view;
    }
}