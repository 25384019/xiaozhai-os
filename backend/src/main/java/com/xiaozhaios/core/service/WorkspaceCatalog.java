package com.xiaozhaios.core.service;

import java.util.List;
import java.util.Optional;

/**
 * 工作台应用目录（服务端定义的全局元数据，不落库；用户级启停存 ws_app_registry）。
 */
public final class WorkspaceCatalog {

    public record AppDefinition(String appKey, String displayName, String routePath, String iconKey) {
    }

    public static final List<AppDefinition> APPS = List.of(
            new AppDefinition("files", "文件", "/files", "folder"),
            new AppDefinition("kb", "知识库", "/kb", "book"),
            new AppDefinition("chat", "AI 对话", "/chat", "chat"),
            new AppDefinition("tasks", "任务", "/tasks", "tasks"),
            new AppDefinition("approvals", "审批", "/approvals", "shield"),
            new AppDefinition("memory", "记忆", "/memory", "brain"),
            new AppDefinition("music", "音乐", "/music", "music"),
            new AppDefinition("timer", "番茄钟", "/timer", "timer"),
            // P0 补全（AC-TOOL-001）：计算器与单位换算（仅追加一条应用定义）
            new AppDefinition("calculator", "计算器", "/calculator", "calculator"),
            new AppDefinition("providers", "模型供应商", "/providers", "plug"),
            new AppDefinition("extensions", "扩展工具", "/extensions", "grid"),
            new AppDefinition("audit", "审计", "/audit", "list"),
            new AppDefinition("settings", "设置", "/settings", "settings")
    );

    private WorkspaceCatalog() {
    }

    public static Optional<AppDefinition> find(String appKey) {
        if (appKey == null) {
            return Optional.empty();
        }
        return APPS.stream().filter(a -> a.appKey().equals(appKey)).findFirst();
    }

    public static List<String> allKeys() {
        return APPS.stream().map(AppDefinition::appKey).toList();
    }
}
