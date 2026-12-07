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
 */
@Service
public class ToolCatalogService {

    private final ExtToolDefinitionMapper definitionMapper;
    private final ExtToolUserStateMapper userStateMapper;

    public ToolCatalogService(ExtToolDefinitionMapper definitionMapper,
                              ExtToolUserStateMapper userStateMapper) {
        this.definitionMapper = definitionMapper;
        this.userStateMapper = userStateMapper;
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
