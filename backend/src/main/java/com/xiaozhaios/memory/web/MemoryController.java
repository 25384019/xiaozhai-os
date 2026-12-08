package com.xiaozhaios.memory.web;

import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.memory.dto.MemoryCreateRequest;
import com.xiaozhaios.memory.dto.MemoryEntryView;
import com.xiaozhaios.memory.dto.MemoryPatchRequest;
import com.xiaozhaios.memory.dto.PageResult;
import com.xiaozhaios.memory.service.MemoryService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * 长期记忆接口，严格对齐 OpenAPI：
 * <ul>
 *   <li>{@code GET/POST /api/v1/memories}</li>
 *   <li>{@code PATCH/DELETE /api/v1/memories/{memoryId}}</li>
 * </ul>
 * 响应体直接返回 OpenAPI 对象本身（不包 ApiResponse）。
 */
@RestController
@RequestMapping("/api/v1/memories")
public class MemoryController {

    private final MemoryService memoryService;

    public MemoryController(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @GetMapping
    public PageResult<MemoryEntryView> list(@RequestParam(required = false) String status,
                                            @RequestParam(required = false) String category,
                                            @RequestParam(defaultValue = "50") int limit,
                                            @RequestParam(required = false) String cursor) {
        String ownerId = CurrentUserContext.requireUserId();
        return memoryService.list(ownerId, status, category, limit, cursor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MemoryEntryView create(@RequestBody MemoryCreateRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return memoryService.create(ownerId, request);
    }

    @PatchMapping("/{memoryId}")
    public MemoryEntryView patch(@PathVariable String memoryId,
                                 @RequestBody MemoryPatchRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return memoryService.patch(ownerId, memoryId, request);
    }

    /**
     * 记忆检索（只返回当前有效、未撤销/未替代的条目）。
     *
     * <p>新增接口而不是扩展 {@code GET /memories} 的语义：列表接口按状态/分类分页，
     * 检索接口按关键词匹配，两者排序与过滤口径不同，混在一个参数集里会让
     * "为什么这条没出现"难以解释。原 {@code GET /memories} 契约保持不变。</p>
     */
    @GetMapping("/search")
    public PageResult<MemoryEntryView> search(@RequestParam(required = false) String query,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(defaultValue = "50") int limit,
                                              @RequestParam(required = false) String cursor) {
        String ownerId = CurrentUserContext.requireUserId();
        return memoryService.search(ownerId, query, category, limit, cursor);
    }

    /**
     * 记忆使用日志（注入/更正/撤销/检索的完整痕迹，本人维度）。
     *
     * @param memoryId 可选：只看某一条记忆的命中链
     */
    @GetMapping("/usage-logs")
    public PageResult<MemoryService.MemoryUsageView> usageLogs(
            @RequestParam(required = false) String memoryId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor) {
        String ownerId = CurrentUserContext.requireUserId();
        return memoryService.listUsageLogs(ownerId, memoryId, limit, cursor);
    }

    /** 撤销记忆：204，撤销后立即阻断新检索。expectedVersion 必填（并发撤销保护）。 */
    @DeleteMapping("/{memoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable String memoryId,
                       @RequestParam Long expectedVersion) {
        String ownerId = CurrentUserContext.requireUserId();
        memoryService.revoke(ownerId, memoryId, expectedVersion);
    }
}
