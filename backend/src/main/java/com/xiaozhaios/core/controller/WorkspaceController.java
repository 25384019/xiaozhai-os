package com.xiaozhaios.core.controller;

import com.xiaozhaios.core.dto.CoreDtos;
import com.xiaozhaios.core.service.WorkspaceService;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作台接口：应用列表与启停、最近打开、通知中心。
 */
@RestController
@RequestMapping("/api/v1/workspace")
public class WorkspaceController {

    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping("/apps")
    public PageResponse<CoreDtos.AppView> listApps() {
        return workspaceService.listApps(CurrentUserContext.requireUserId());
    }

    @PatchMapping("/apps/{appKey}")
    public CoreDtos.AppView setAppEnabled(@PathVariable String appKey,
                                          @RequestBody CoreDtos.AppToggleRequest request) {
        if (request == null || request.enabled() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "enabled 必填");
        }
        return workspaceService.setAppEnabled(CurrentUserContext.requireUserId(), appKey, request.enabled());
    }

    @GetMapping("/recent")
    public PageResponse<CoreDtos.RecentView> listRecent(@RequestParam(required = false) String cursor,
                                                        @RequestParam(required = false) Integer limit) {
        return workspaceService.listRecent(CurrentUserContext.requireUserId(), cursor, limit);
    }

    @PostMapping("/recent")
    public CoreDtos.RecentView upsertRecent(@RequestBody CoreDtos.RecentCreateRequest request) {
        if (request == null || request.appKey() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "appKey 必填");
        }
        return workspaceService.upsertRecent(CurrentUserContext.requireUserId(),
                request.appKey(), request.targetRefId());
    }

    @GetMapping("/notifications")
    public PageResponse<CoreDtos.NotificationView> listNotifications(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return workspaceService.listNotifications(CurrentUserContext.requireUserId(), cursor, limit);
    }

    @PostMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable String id) {
        workspaceService.markNotificationRead(CurrentUserContext.requireUserId(), id);
    }
}
