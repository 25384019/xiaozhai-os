package com.xiaozhaios.kernel.security;

import java.util.Optional;

/**
 * Contract implemented by the `auth` module to resolve an active session from a SHA-256 token hash.
 */
public interface TokenSessionResolver {

    Optional<CurrentUser> resolveByTokenHash(String tokenHash);
}
