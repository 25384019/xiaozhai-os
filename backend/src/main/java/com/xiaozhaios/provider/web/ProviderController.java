package com.xiaozhaios.provider.web;

import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.provider.dto.PageResult;
import com.xiaozhaios.provider.dto.ProviderConfigView;
import com.xiaozhaios.provider.dto.ProviderCreateRequest;
import com.xiaozhaios.provider.dto.ProviderPatchRequest;
import com.xiaozhaios.provider.dto.ProviderProbeView;
import com.xiaozhaios.provider.service.ProviderService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模型供应商配置接口，严格对齐 OpenAPI：
 * <ul>
 *   <li>{@code GET/POST /api/v1/providers}</li>
 *   <li>{@code PATCH/DELETE /api/v1/providers/{providerId}}</li>
 *   <li>{@code POST /api/v1/providers/{providerId}/probe}</li>
 * </ul>
 * 响应体直接返回 OpenAPI 对象本身（不包 ApiResponse）。
 */
@RestController
@RequestMapping("/api/v1/providers")
public class ProviderController {

    private final ProviderService providerService;

    public ProviderController(ProviderService providerService) {
        this.providerService = providerService;
    }

    /** 列表只回显掩码密钥。 */
    @GetMapping
    public PageResult<ProviderConfigView> list() {
        String ownerId = CurrentUserContext.requireUserId();
        return providerService.list(ownerId);
    }

    /** 创建配置：加密保存密钥，仅返回掩码。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProviderConfigView create(@RequestBody ProviderCreateRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return providerService.create(ownerId, request);
    }

    /** 编辑配置：未重填密钥则保留原凭据。 */
    @PatchMapping("/{providerId}")
    public ProviderConfigView patch(@PathVariable String providerId,
                                    @RequestBody ProviderPatchRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return providerService.patch(ownerId, providerId, request);
    }

    /** 停用并撤销凭据，返回 204。 */
    @DeleteMapping("/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String providerId) {
        String ownerId = CurrentUserContext.requireUserId();
        providerService.delete(ownerId, providerId);
    }

    /** 最小连通性探测，并回写状态与能力快照。 */
    @PostMapping("/{providerId}/probe")
    public ProviderProbeView probe(@PathVariable String providerId) {
        String ownerId = CurrentUserContext.requireUserId();
        return providerService.probe(ownerId, providerId);
    }
}
