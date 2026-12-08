package com.xiaozhaios.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * MCP 客户端总配置（前缀 {@code xiaozhai.mcp}）。
 *
 * <p><b>默认关闭</b>：{@link #enabled} 与每个服务端的 {@code enabled} 都默认 false。
 * 只有显式打开后，{@code /api/v1/mcp/**} 才会真正发起出站请求；关闭状态下调用一律
 * 在网关层被拒绝（不触网、不写库），保证"接入外部工具"不会成为默认攻击面。</p>
 */
@ConfigurationProperties(prefix = "xiaozhai.mcp")
public class McpProperties {

    /** 总开关，默认关闭。 */
    private boolean enabled = false;

    /**
     * 经 REST 直连调用 {@code tools/call} 时是否强制要求审批单，默认 true。
     *
     * <p>MCP 工具一律按 HIGH 风险登记，外部副作用无法在本侧确认幂等，
     * 因此直连路径必须携带已批准的审批单（一次性消费）。
     * Agent 任务路径的审批由执行状态机在更早的阶段完成，不受此开关影响。</p>
     */
    private boolean requireApproval = true;

    /**
     * 允许的额外主机名白名单（内网域名）。默认只允许回环/私有地址；
     * 真实内网域名（如 {@code mcp.internal}）必须显式列出，避免任意域名出站。
     */
    private List<String> allowlist = new ArrayList<>();

    private List<Server> servers = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isRequireApproval() {
        return requireApproval;
    }

    public void setRequireApproval(boolean requireApproval) {
        this.requireApproval = requireApproval;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getAllowlist() {
        return allowlist;
    }

    public void setAllowlist(List<String> allowlist) {
        this.allowlist = allowlist == null ? new ArrayList<>() : allowlist;
    }

    public List<Server> getServers() {
        return servers;
    }

    public void setServers(List<Server> servers) {
        this.servers = servers == null ? new ArrayList<>() : servers;
    }

    /** 单个服务端的配置项（application.yml 中 {@code xiaozhai.mcp.servers[*]}）。 */
    public static class Server {
        private String serverId;
        private String name;
        private String url;
        private String secretRefId;
        private String transport = "STREAMABLE_HTTP";
        private boolean enabled = false;
        private int timeoutMs = McpServerConfig.DEFAULT_TIMEOUT_MS;

        public String getServerId() {
            return serverId;
        }

        public void setServerId(String serverId) {
            this.serverId = serverId;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getSecretRefId() {
            return secretRefId;
        }

        public void setSecretRefId(String secretRefId) {
            this.secretRefId = secretRefId;
        }

        public String getTransport() {
            return transport;
        }

        public void setTransport(String transport) {
            this.transport = transport;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }
}