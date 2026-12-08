package com.xiaozhaios.auth.controller;

import com.xiaozhaios.auth.dto.AuthDtos;
import com.xiaozhaios.auth.service.AuthService;
import com.xiaozhaios.core.web.PageResponse;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证与授权接口：路径 / 请求体 / 响应体严格对齐 OpenAPI。
 * 响应体直接返回业务对象，不再包 ApiResponse。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthDtos.UserProfileView register(@RequestBody AuthDtos.RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    public AuthDtos.LoginResponse login(@RequestBody AuthDtos.LoginRequest request,
                                        HttpServletRequest httpRequest,
                                        HttpServletResponse httpResponse) {
        try {
            // 只使用 TCP 远端地址做限流维度：X-Forwarded-For 可被客户端伪造，
            // 会让攻击者通过轮换头部绕过限流。反向代理部署时可在此处接入可信代理头解析。
            return authService.login(request, httpRequest.getRemoteAddr());
        } catch (BizException ex) {
            // 429 响应必须带 Retry-After（RFC 9110），前端据此做退避
            if (ex.getErrorCode() == ErrorCode.RATE_LIMITED && ex.getRetryAfterSeconds() != null) {
                httpResponse.setHeader("Retry-After", String.valueOf(ex.getRetryAfterSeconds()));
            }
            throw ex;
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        authService.logout();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public AuthDtos.UserProfileView me() {
        return authService.me();
    }

    @GetMapping("/grants")
    public PageResponse<AuthDtos.GrantView> listGrants(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return authService.listGrants(status, cursor, limit);
    }

    @PostMapping("/grants")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthDtos.GrantView createGrant(@RequestBody AuthDtos.CreateGrantRequest request) {
        return authService.createGrant(request);
    }

    @PostMapping("/grants/{grantId}/revoke")
    public AuthDtos.GrantView revokeGrant(@PathVariable String grantId) {
        return authService.revokeGrant(grantId);
    }

    @GetMapping("/approvals")
    public PageResponse<AuthDtos.ApprovalView> listApprovals(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return authService.listApprovals(status, cursor, limit);
    }

    @PostMapping("/approvals/{approvalId}/decision")
    public AuthDtos.ApprovalView decideApproval(@PathVariable String approvalId,
                                                @RequestBody AuthDtos.DecisionRequest request) {
        return authService.decideApproval(approvalId, request);
    }
}
