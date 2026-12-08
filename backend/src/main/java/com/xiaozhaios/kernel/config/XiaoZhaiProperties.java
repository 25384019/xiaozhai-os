package com.xiaozhaios.kernel.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "xiaozhai")
public class XiaoZhaiProperties {

    private Storage storage = new Storage();
    private Security security = new Security();
    private Auth auth = new Auth();

    public Storage getStorage() {
        return storage;
    }

    public void setStorage(Storage storage) {
        this.storage = storage;
    }

    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security;
    }

    public Auth getAuth() {
        return auth;
    }

    public void setAuth(Auth auth) {
        this.auth = auth;
    }

    public static class Storage {
        private String rootDir = "./data/storage";
        private long maxFileSizeBytes = 52428800L;

        public String getRootDir() {
            return rootDir;
        }

        public void setRootDir(String rootDir) {
            this.rootDir = rootDir;
        }

        public long getMaxFileSizeBytes() {
            return maxFileSizeBytes;
        }

        public void setMaxFileSizeBytes(long maxFileSizeBytes) {
            this.maxFileSizeBytes = maxFileSizeBytes;
        }
    }

    public static class Security {
        private String masterKey = "dev-only-32-byte-master-key-0001";
        private int keyVersion = 1;
        private Outbound outbound = new Outbound();

        public String getMasterKey() {
            return masterKey;
        }

        public void setMasterKey(String masterKey) {
            this.masterKey = masterKey;
        }

        public int getKeyVersion() {
            return keyVersion;
        }

        public void setKeyVersion(int keyVersion) {
            this.keyVersion = keyVersion;
        }

        public Outbound getOutbound() {
            return outbound;
        }

        public void setOutbound(Outbound outbound) {
            this.outbound = outbound;
        }
    }

    public static class Outbound {
        private List<String> allowlist = new ArrayList<>();
        private List<String> privateAllowlist = new ArrayList<>();
        private int connectTimeoutMs = 10000;
        private int readTimeoutMs = 60000;

        public List<String> getAllowlist() {
            return allowlist;
        }

        public void setAllowlist(List<String> allowlist) {
            this.allowlist = allowlist;
        }

        /** 仅显式列入「允许私网」的主机才可解析到回环/内网地址；与 allowlist 分开。 */
        public List<String> getPrivateAllowlist() {
            return privateAllowlist;
        }

        public void setPrivateAllowlist(List<String> privateAllowlist) {
            this.privateAllowlist = privateAllowlist;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }
    }

    public static class Auth {
        private int sessionTtlHours = 168;

        public int getSessionTtlHours() {
            return sessionTtlHours;
        }

        public void setSessionTtlHours(int sessionTtlHours) {
            this.sessionTtlHours = sessionTtlHours;
        }
    }
}
