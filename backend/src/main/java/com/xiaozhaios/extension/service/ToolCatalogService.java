package com.xiaozhaios.extension.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.extension.dto.ToolCatalogItem;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.entity.ExtToolDefinition;
import com.xiaozhaios.extension.entity.ExtToolUserState;
import com.xiaozhaios.extension.mapper.ExtToolDefinitionMapper;
import com.xiaozhaios.extension.mapper.ExtToolUserStateMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.extension.spi.ToolVisibilityPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具目录服务：全局定义（只读）叠加用户级启停开关。
 *
 * <p>安全边界：本服务**从不写 ext_tool_definition**，只写 ext_tool_user_state，
 * 因此任何用户都无法篡改全局工具的风险等级或 Schema。</p>
 *
 * <p><b>外部工具（mcp.*）的用户隔离</b>：{@code ext_tool_definition} 是全局表（无 owner 列），
 * 而 MCP 工具是「某个用户自己接入的服务端」发现的。若只按前缀直通，
 * A 接入的工具就会出现在 B 的目录里。因此通过可选的 {@link ToolVisibilityPort}
 * 再做一次「这个工具对这个用户可见吗」的判定；取不到实现时
 * <b>fail-closed</b>（mcp.* 一律不可见），绝不默认放行。</p>
 */
@Service
public class ToolCatalogService {

    private final ExtToolDefinitionMapper definitionMapper;
    private final ExtToolUserStateMapper userStateMapper;
    /** 外部工具可见性判定口；MCP 模块未装配时为 null → mcp.* 一律不可见。 */
    private final ObjectProvider<ToolVisibilityPort> visibilityProvider;

    public ToolCatalogService(ExtToolDefinitionMapper definitionMapper,
                              ExtToolUserStateMapper userStateMapper) {
        this(definitionMapper, userStateMapper, null);
    }

    /**
     * Spring 装配入口。
     *
     * <p>类上有两个构造器时必须显式指定用哪个，否则 Spring 会因为没有默认构造器
     * 直接启动失败（实测：{@code NoSuchMethodException: <init>()}）。
     * 标在参数更多的那一个上，保留两参构造器给既有单测直接用。</p>
     */
    @org.springframework.beans.factory.annotation.Autowired
    public ToolCatalogService(ExtToolDefinitionMapper definitionMapper,
                              ExtToolUserStateMapper userStateMapper,
                              ObjectProvider<ToolVisibilityPort> visibilityProvider) {
        this.definitionMapper = definitionMapper;
        this.userStateMapper = userStateMapper;
        this.visibilityProvider = visibilityProvider;
    }

    /**
     * 该工具定义对当前用户是否可见（供目录、查找、启停三处共用口径）。
     *
     * <p>非外部工具键恒为可见；外部工具键必须有实现且判定通过。</p>
     */
    public boolean isVisibleTo(String ownerId, String toolKey, String toolVersion) {
        if (!ToolVisibilityPort.isExternalToolKey(toolKey)) {
            return true;
        }
        ToolVisibilityPort port = visibilityProvider == null ? null : visibilityProvider.getIfAvailable();
        if (port == null) {
            return false;
        }
        try {
            return port.visibleTo(ownerId, toolKey, toolVersion);
        } catch (RuntimeException ex) {
            // 判定异常时按不可见处理（fail-closed），不因读不到状态就泄露工具
            return false;
        }
    }

    /**
     * 用户工具目录：items / nextCursor / hasMore / total。
     * cursor 为偏移量字符串（P0 简化实现，与其它列表接口保持一致）。
     */
    public Map<String, Object> listCatalog(String ownerId, String cursor, Integer limit) {
        int pageSize = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        int offset = parseCursor(cursor);

        List<ExtToolDefinition> definitions = definitionMapper.selectList(
                new LambdaQueryWrapper<ExtToolDefinition>()
                        .eq(ExtToolDefinition::getStatus, "ACTIVE")
                        .orderByAsc(ExtToolDefinition::getToolKey)
                        .orderByAsc(ExtToolDefinition::getToolVersion));

        Map<String, Boolean> userStates = loadUserStates(ownerId);

        List<ToolCatalogItem> all = new ArrayList<>(definitions.size());
        for (ExtToolDefinition def : definitions) {
            // 外部工具必须同时满足「对该用户可见」，否则不出现在目录里
            if (!isVisibleTo(ownerId, def.getToolKey(), def.getToolVersion())) {
                continue;
            }
            boolean enabled = userStates.getOrDefault(stateKey(def.getToolKey(), def.getToolVersion()), Boolean.TRUE);
            all.add(new ToolCatalogItem(def.getToolKey(), def.getToolVersion(), enabled,
                    def.getRiskLevel(), def.getInputSchema(), def.getOutputSchema()));
        }

        List<ToolCatalogItem> items = slice(all, offset, pageSize);
        boolean hasMore = offset + pageSize < all.size();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", hasMore ? String.valueOf(offset + pageSize) : null);
        body.put("hasMore", hasMore);
        body.put("total", all.size());
        return body;
    }

    /**
     * 修改本人指定版本工具的启停（upsert ext_tool_user_state，乐观锁 version 递增）。
     */
    @Transactional
    public ToolCatalogItem updateState(String ownerId, String toolKey, String toolVersion, Boolean enabled) {
        if (toolKey == null || toolKey.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "toolKey 不能为空");
        }
        if (toolVersion == null || toolVersion.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "toolVersion 不能为空");
        }
        if (enabled == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "enabled 不能为空");
        }
        // 外部工具：先做可见性判定，不可见的工具按「不存在」处理（统一 404 隐身），
        // 避免通过 PATCH 探测别人接入了哪些 MCP 工具。
        if (!isVisibleTo(ownerId, toolKey, toolVersion)) {
            throw BizException.notFoundOrUnauthorized();
        }
        ExtToolDefinition definition = definitionMapper.selectOne(
                new LambdaQueryWrapper<ExtToolDefinition>()
                        .eq(ExtToolDefinition::getToolKey, toolKey)
                        .eq(ExtToolDefinition::getToolVersion, toolVersion)
                        .eq(ExtToolDefinition::getStatus, "ACTIVE")
                        .last("LIMIT 1"));
        if (definition == null) {
            throw BizException.notFoundOrUnauthorized();
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ExtToolUserState state = userStateMapper.selectOne(
                new LambdaQueryWrapper<ExtToolUserState>()
                        .eq(ExtToolUserState::getOwnerId, ownerId)
                        .eq(ExtToolUserState::getToolKey, toolKey)
                        .eq(ExtToolUserState::getToolVersion, toolVersion)
                        .last("LIMIT 1"));
        if (state == null) {
            state = new ExtToolUserState();
            state.setStateId(IdGenerator.nextId("tus_"));
            state.setOwnerId(ownerId);
            state.setToolKey(toolKey);
            state.setToolVersion(toolVersion);
            state.setEnabled(enabled);
            state.setVersion(1L);
            state.setCreatedAt(now);
            state.setUpdatedAt(now);
            userStateMapper.insert(state);
        } else {
            state.setEnabled(enabled);
            state.setVersion(state.getVersion() == null ? 2L : state.getVersion() + 1L);
            state.setUpdatedAt(now);
            userStateMapper.updateById(state);
        }

        return new ToolCatalogItem(definition.getToolKey(), definition.getToolVersion(), enabled,
                definition.getRiskLevel(), definition.getInputSchema(), definition.getOutputSchema());
    }

    /** 全部 ACTIVE 工具定义（供 Agent 规划器生成 ToolSpec）。 */
    public List<ToolDefinitionView> listActiveDefinitions() {
        List<ExtToolDefinition> definitions = definitionMapper.selectList(
                new LambdaQueryWrapper<ExtToolDefinition>()
                        .eq(ExtToolDefinition::getStatus, "ACTIVE")
                        .orderByAsc(ExtToolDefinition::getToolKey));
        List<ToolDefinitionView> views = new ArrayList<>(definitions.size());
        for (ExtToolDefinition def : definitions) {
            views.add(toView(def));
        }
        return views;
    }

    /**
     * 某用户可见的 ACTIVE 工具定义（供 Agent 规划器生成 ToolSpec）。
     *
     * <p>关键点：规划器只能看到<b>当前用户</b>可用的工具。
     * 用无 owner 的重载会让 A 接入的 MCP 工具进入 B 的规划上下文——
     * 模型会据此规划出 B 根本无法执行的步骤。</p>
     */
    public List<ToolDefinitionView> listActiveDefinitions(String ownerId) {
        List<ToolDefinitionView> all = listActiveDefinitions();
        List<ToolDefinitionView> visible = new ArrayList<>(all.size());
        for (ToolDefinitionView view : all) {
            if (isVisibleTo(ownerId, view.toolKey(), view.toolVersion())) {
                visible.add(view);
            }
        }
        return visible;
    }

    /** 按 toolKey + toolVersion 查 ACTIVE 定义；不存在返回 null（调用方决定降级策略）。 */
    public ToolDefinitionView findActive(String toolKey, String toolVersion) {
        if (toolKey == null || toolKey.isBlank()) {
            return null;
        }
        LambdaQueryWrapper<ExtToolDefinition> wrapper = new LambdaQueryWrapper<ExtToolDefinition>()
                .eq(ExtToolDefinition::getToolKey, toolKey)
                .eq(ExtToolDefinition::getStatus, "ACTIVE");
        if (toolVersion != null && !toolVersion.isBlank()) {
            wrapper.eq(ExtToolDefinition::getToolVersion, toolVersion);
        }
        wrapper.orderByDesc(ExtToolDefinition::getToolVersion).last("LIMIT 1");
        return toView(definitionMapper.selectOne(wrapper));
    }

    /**
     * 按 owner 查 ACTIVE 定义：外部工具还对 owner 不可见时返回 null。
     *
     * <p>与 {@link #findActive(String, String)} 分开而不是直接改进原方法：
     * 原方法有两处既有调用（Agent 执行器 / 内置执行器写操作判定），
     * 它们的语义是「这个工具定义本身存不存在」，不该被可见性改写；
     * 需要安全语义的调用点显式用本方法，意图更清楚。</p>
     */
    public ToolDefinitionView findActiveForOwner(String ownerId, String toolKey, String toolVersion) {
        ToolDefinitionView view = findActive(toolKey, toolVersion);
        if (view == null) {
            return null;
        }
        if (!isVisibleTo(ownerId, view.toolKey(), view.toolVersion())) {
            return null;
        }
        return view;
    }

    /** 用户是否启用了该工具（无用户级记录时默认启用）。 */
    public boolean isEnabledForUser(String ownerId, String toolKey, String toolVersion) {
        ExtToolUserState state = userStateMapper.selectOne(
                new LambdaQueryWrapper<ExtToolUserState>()
                        .eq(ExtToolUserState::getOwnerId, ownerId)
                        .eq(ExtToolUserState::getToolKey, toolKey)
                        .eq(ExtToolUserState::getToolVersion, toolVersion)
                        .last("LIMIT 1"));
        return state == null || Boolean.TRUE.equals(state.getEnabled());
    }

    private Map<String, Boolean> loadUserStates(String ownerId) {
        List<ExtToolUserState> states = userStateMapper.selectList(
                new LambdaQueryWrapper<ExtToolUserState>().eq(ExtToolUserState::getOwnerId, ownerId));
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (ExtToolUserState state : states) {
            result.put(stateKey(state.getToolKey(), state.getToolVersion()), Boolean.TRUE.equals(state.getEnabled()));
        }
        return result;
    }

    private static ToolDefinitionView toView(ExtToolDefinition def) {
        if (def == null) {
            return null;
        }
        return new ToolDefinitionView(def.getToolKey(), def.getToolVersion(), def.getOwnerAppKey(),
                def.getRiskLevel(), def.getIdempotentMode(), def.getInputSchema(), def.getOutputSchema());
    }

    private static String stateKey(String toolKey, String toolVersion) {
        return toolKey + "@" + toolVersion;
    }

    private static int parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(cursor.trim()));
        } catch (NumberFormatException ex) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "cursor 非法");
        }
    }

    private static <T> List<T> slice(List<T> source, int offset, int pageSize) {
        if (offset >= source.size()) {
            return List.of();
        }
        int end = Math.min(source.size(), offset + pageSize);
        return new ArrayList<>(source.subList(offset, end));
    }
}
