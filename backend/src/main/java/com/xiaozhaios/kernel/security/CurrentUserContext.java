package com.xiaozhaios.kernel.security;

import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;

import java.util.Optional;

public final class CurrentUserContext {

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    private CurrentUserContext() {
    }

    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    public static Optional<CurrentUser> current() {
        return Optional.ofNullable(HOLDER.get());
    }

    public static CurrentUser require() {
        CurrentUser user = HOLDER.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    public static String requireUserId() {
        return require().userId();
    }

    /**
     * Enforces private resource ownership; throws 404 (no existence leak) if mismatch.
     */
    public static void assertOwner(String resourceOwnerId) {
        String currentUserId = requireUserId();
        if (resourceOwnerId == null || !currentUserId.equals(resourceOwnerId)) {
            throw BizException.notFoundOrUnauthorized();
        }
    }

    public static void clear() {
        HOLDER.remove();
    }
}
