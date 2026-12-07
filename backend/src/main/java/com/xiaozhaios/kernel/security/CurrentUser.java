package com.xiaozhaios.kernel.security;

/**
 * Authenticated principal resolved from Bearer Token -> SHA-256 -> auth_session.
 */
public record CurrentUser(
        String userId,
        String username,
        String role,
        String sessionId,
        String timezone
) {
    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
