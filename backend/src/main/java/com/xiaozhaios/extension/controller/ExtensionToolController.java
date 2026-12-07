package com.xiaozhaios.extension.controller;

import com.xiaozhaios.extension.dto.ToolCatalogItem;
import com.xiaozhaios.extension.dto.UpdateToolStateRequest;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工具目录接口（工具扩展模块 P0）。
 *
 * <p>GET /api/v1/extensions/tools —— 本人工具目录及启停状态；
 * PATCH /api/v1/extensions/tools/{toolKey} —— 修改本人指定版本工具启停。</p>
 *
 * <p>响应体直接返回 OpenAPI 定义的对象本身（不包 ApiResponse）。</p>
 */
@RestController
@RequestMapping("/api/v1/extensions")
public class ExtensionToolController {

    private final ToolCatalogService toolCatalogService;

    public ExtensionToolController(ToolCatalogService toolCatalogService) {
        this.toolCatalogService = toolCatalogService;
    }

    @GetMapping("/tools")
    public Map<String, Object> listTools(@RequestParam(value = "cursor", required = false) String cursor,
                                         @RequestParam(value = "limit", required = false) Integer limit) {
        String ownerId = CurrentUserContext.requireUserId();
        return toolCatalogService.listCatalog(ownerId, cursor, limit);
    }

    @PatchMapping("/tools/{toolKey}")
    public ToolCatalogItem updateToolState(@PathVariable("toolKey") String toolKey,
                                           @RequestBody(required = false) UpdateToolStateRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        String ownerId = CurrentUserContext.requireUserId();
        return toolCatalogService.updateState(ownerId, toolKey, request.toolVersion(), request.enabled());
    }
}
