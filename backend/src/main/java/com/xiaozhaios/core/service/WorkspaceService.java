package com.xiaozhaios.core.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.entity.WsAppRegistry;
import com.xiaozhaios.core.entity.WsNotification;
import com.xiaozhaios.core.entity.WsRecentApp;
import com.xiaozhaios.core.mapper.WsAppRegistryMapper;
import com.xiaozhaios.core.mapper.WsNotificationMapper;
import com.xiaozhaios.core.mapper.WsRecentAppMapper;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.core.web.Paging;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作台服务：应用启停、最近打开、通知中心。
 */
@Service
public class WorkspaceService {

    private final WsAppRegistryMapper appRegistryMapper;
    private final WsRecentAppMapper recentAppMapper;
    private final WsNotificationMapper notificationMapper;

    public WorkspaceService(WsAppRegistryMapper appRegistryMapper,
                            WsRecentAppMapper recentAppMapper,
                            WsNotificationMapper notificationMapper) {
        this.appRegistryMapper = appRegistryMapper;
        this.recentAppMapper = recentAppMapper;
        this.notificationMapper = notificationMapper;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- 应用

    public PageResponse<CoreDtos.AppView> listApps(String ownerId) {
        Map<String, Boolean> overrides = appOverrides(ownerId);
        List<CoreDtos.AppView> views = WorkspaceCatalog.APPS.stream()
                .map(app -> new CoreDtos.AppView(
                        app.appKey(),
                        app.displayName(),
                        overrides.getOrDefault(app.appKey(), Boolean.TRUE),
                        app.routePath(),
                        app.iconKey()))
                .toList();
        return PageResponse.of(views);
    }

    @Transactional
    public CoreDtos.AppView setAppEnabled(String ownerId, String appKey, Boolean enabled) {
        WorkspaceCatalog.AppDefinition app = WorkspaceCatalog.find(appKey)
                .orElseThrow(() -> new BizException(ErrorCode.VALIDATION_ERROR, "未知应用: " + appKey));
        boolean target = !Boolean.FALSE.equals(enabled);
        WsAppRegistry existing = appRegistryMapper.selectOne(Wrappers.<WsAppRegistry>lambdaQuery()
                .eq(WsAppRegistry::getOwnerId, ownerId)
                .eq(WsAppRegistry::getAppKey, appKey));
        if (existing == null) {
            WsAppRegistry row = new WsAppRegistry();
            row.setRegistryId(com.xiaozhaios.kernel.util.IdGenerator.nextId("war_"));
            row.setOwnerId(ownerId);
            row.setAppKey(appKey);
            row.setUserEnabled(target);
            appRegistryMapper.insert(row);
        } else {
            appRegistryMapper.update(null, Wrappers.<WsAppRegistry>lambdaUpdate()
                    .eq(WsAppRegistry::getRegistryId, existing.getRegistryId())
                    .set(WsAppRegistry::getUserEnabled, target)
                    .set(WsAppRegistry::getUpdatedAt, utcNow()));
        }
        return new CoreDtos.AppView(app.appKey(), app.displayName(), target, app.routePath(), app.iconKey());
    }

    private Map<String, Boolean> appOverrides(String ownerId) {
        Map<String, Boolean> overrides = new HashMap<>();
        for (WsAppRegistry row : appRegistryMapper.selectList(Wrappers.<WsAppRegistry>lambdaQuery()
                .eq(WsAppRegistry::getOwnerId, ownerId))) {
            overrides.put(row.getAppKey(), !Boolean.FALSE.equals(row.getUserEnabled()));
        }
        return overrides;
    }

    // ---------------------------------------------------------------- 最近打开

    public PageResponse<CoreDtos.RecentView> listRecent(String ownerId, String cursor, Integer limit) {
        List<WsRecentApp> rows = recentAppMapper.selectList(Wrappers.<WsRecentApp>lambdaQuery()
                .eq(WsRecentApp::getOwnerId, ownerId)
                .orderByDesc(WsRecentApp::getLastOpenedAt));
        List<CoreDtos.RecentView> views = rows.stream()
                .map(row -> new CoreDtos.RecentView(row.getAppKey(), row.getTargetRefId(),
                        row.getLastOpenedAt() == null ? null : row.getLastOpenedAt().toInstant(ZoneOffset.UTC)))
                .toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public CoreDtos.RecentView upsertRecent(String ownerId, String appKey, String targetRefId) {
        if (appKey == null || appKey.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "appKey 不能为空");
        }
        if (appKey.length() > 64) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "appKey 过长");
        }
        LocalDateTime now = utcNow();
        WsRecentApp existing = recentAppMapper.selectOne(Wrappers.<WsRecentApp>lambdaQuery()
                .eq(WsRecentApp::getOwnerId, ownerId)
                .eq(WsRecentApp::getAppKey, appKey));
        if (existing == null) {
            WsRecentApp row = new WsRecentApp();
            row.setRecentId(com.xiaozhaios.kernel.util.IdGenerator.nextId("wra_"));
            row.setOwnerId(ownerId);
            row.setAppKey(appKey);
            row.setTargetRefId(targetRefId);
            row.setLastOpenedAt(now);
            recentAppMapper.insert(row);
            return new CoreDtos.RecentView(row.getAppKey(), row.getTargetRefId(), now.toInstant(ZoneOffset.UTC));
        }
        recentAppMapper.update(null, Wrappers.<WsRecentApp>lambdaUpdate()
                .eq(WsRecentApp::getRecentId, existing.getRecentId())
                .set(WsRecentApp::getTargetRefId, targetRefId)
                .set(WsRecentApp::getLastOpenedAt, now)
                .set(WsRecentApp::getUpdatedAt, now));
        return new CoreDtos.RecentView(appKey, targetRefId, now.toInstant(ZoneOffset.UTC));
    }

    // ---------------------------------------------------------------- 通知

    public PageResponse<CoreDtos.NotificationView> listNotifications(String ownerId, String cursor, Integer limit) {
        List<WsNotification> rows = notificationMapper.selectList(Wrappers.<WsNotification>lambdaQuery()
                .eq(WsNotification::getOwnerId, ownerId)
                .orderByDesc(WsNotification::getCreatedAt));
        List<CoreDtos.NotificationView> views = rows.stream()
                .map(row -> new CoreDtos.NotificationView(
                        row.getNotificationId(),
                        row.getTitle(),
                        row.getSummary(),
                        Boolean.TRUE.equals(row.getIsRead()),
                        row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant(ZoneOffset.UTC)))
                .toList();
        return Paging.slice(views, cursor, limit);
    }

    @Transactional
    public void markNotificationRead(String ownerId, String notificationId) {
        WsNotification row = notificationMapper.selectById(notificationId);
        if (row == null || !ownerId.equals(row.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        if (Boolean.TRUE.equals(row.getIsRead())) {
            return;
        }
        notificationMapper.update(null, Wrappers.<WsNotification>lambdaUpdate()
                .eq(WsNotification::getNotificationId, notificationId)
                .set(WsNotification::getIsRead, true)
                .set(WsNotification::getUpdatedAt, utcNow()));
    }
}
