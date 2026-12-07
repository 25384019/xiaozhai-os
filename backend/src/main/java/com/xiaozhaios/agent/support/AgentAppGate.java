package com.xiaozhaios.agent.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.core.entity.WsAppRegistry;
import com.xiaozhaios.core.mapper.WsAppRegistryMapper;
import com.xiaozhaios.core.service.WorkspaceCatalog;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 应用级启用闸门（AC-EXT-001）。
 *
 * <p>背景：系统里存在两套互不相通的开关——</p>
 * <ul>
 *   <li>{@code ws_app_registry.user_enabled}：工作台「应用」级开关，用户在前端点停用知识库应用；</li>
 *   <li>{@code ext_tool_user_state.enabled}：Agent「工具」级开关。</li>
 * </ul>
 *
 * <p>修复前：用户停用「知识库」应用后，已缓存的 {@code kb.create_note} 工具仍然 enabled，
 * Agent 任务批准后照样真实写入文档。本类把「应用是否启用」补成工具执行前的第三道闸门
 * （另外两道是 {@code assertGrant} 授权校验与 {@code isEnabledForUser} 工具开关）。</p>
 *
 * <p>判定口径：</p>
 * <ol>
 *   <li>工具没有应用归属（{@code ownerAppKey} 为空）→ 不受应用闸门约束，放行；</li>
 *   <li>用户在 {@code ws_app_registry} 有该应用的记录 → 以 {@code user_enabled} 为准；</li>
 *   <li>没有记录 → 默认启用（与 {@code WorkspaceService.listApps} 的默认语义一致）；</li>
 *   <li>查询异常 → <b>fail-closed</b>（当作停用），安全优先。</li>
 * </ol>
 */
@Component
public class AgentAppGate {

    private static final Logger log = LoggerFactory.getLogger(AgentAppGate.class);

    private final WsAppRegistryMapper appRegistryMapper;

    public AgentAppGate(WsAppRegistryMapper appRegistryMapper) {
        this.appRegistryMapper = appRegistryMapper;
    }

    /**
     * 工具所属应用对当前用户是否启用。
     */
    public boolean isAppEnabledForTool(String ownerId, ToolDefinitionView definition) {
        if (definition == null) {
            return true;
        }
        String appKey = resolveAppKey(definition);
        if (appKey == null) {
            return true;
        }
        return isAppEnabled(ownerId, appKey);
    }

    /** 按 ownerId + appKey 查询启用状态（未落库视为默认启用）。 */
    public boolean isAppEnabled(String ownerId, String appKey) {
        if (appKey == null || appKey.isBlank()) {
            return true;
        }
        try {
            WsAppRegistry row = appRegistryMapper.selectOne(new LambdaQueryWrapper<WsAppRegistry>()
                    .eq(WsAppRegistry::getOwnerId, ownerId)
                    .eq(WsAppRegistry::getAppKey, appKey)
                    .last("LIMIT 1"));
            if (row == null) {
                // 没有用户级记录：目录内应用默认启用；目录外 appKey 也不拦（只拦显式停用）
                return true;
            }
            return !Boolean.FALSE.equals(row.getUserEnabled());
        } catch (RuntimeException ex) {
            // 状态未知时按停用处理（fail-closed），绝不因为读不到开关就放行写入
            log.warn("读取应用启停状态失败，按停用处理 ownerId={} appKey={}", ownerId, appKey, ex);
            return false;
        }
    }

    /**
     * 解析工具所属应用：
     * 优先用工具定义里的 {@code ownerAppKey}（{@code ext_tool_definition.owner_app_key}），
     * 缺失时退化为 toolKey 的前缀（{@code kb.create_note} → {@code kb}）。
     */
    public static String resolveAppKey(ToolDefinitionView definition) {
        if (definition == null) {
            return null;
        }
        String ownerAppKey = definition.ownerAppKey();
        if (ownerAppKey != null && !ownerAppKey.isBlank()) {
            return ownerAppKey.trim();
        }
        String toolKey = definition.toolKey();
        if (toolKey == null || toolKey.isBlank()) {
            return null;
        }
        int dot = toolKey.indexOf('.');
        String prefix = dot > 0 ? toolKey.substring(0, dot) : toolKey;
        // 只有目录内应用才作为闸门依据，避免把未知前缀误当应用
        return WorkspaceCatalog.find(prefix).isPresent() ? prefix : null;
    }
}
