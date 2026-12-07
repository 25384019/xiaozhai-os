package com.xiaozhaios.kernel.security;

import com.xiaozhaios.kernel.util.IdGenerator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Stateless Bearer Token filter.
 * Extracts Authorization: Bearer <token>, hashes with SHA-256, and delegates lookup to TokenSessionResolver.
 */
public class BearerTokenAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final TokenSessionResolver tokenSessionResolver;

    public BearerTokenAuthFilter(TokenSessionResolver tokenSessionResolver) {
        this.tokenSessionResolver = tokenSessionResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (StringUtils.hasText(authHeader) && authHeader.startsWith(BEARER_PREFIX)) {
                String rawToken = authHeader.substring(BEARER_PREFIX.length()).trim();
                if (StringUtils.hasText(rawToken)) {
                    String tokenHash = IdGenerator.sha256Hex(rawToken);
                    Optional<CurrentUser> resolved = tokenSessionResolver.resolveByTokenHash(tokenHash);
                    resolved.ifPresent(user -> {
                        CurrentUserContext.set(user);
                        List<SimpleGrantedAuthority> authorities = List.of(
                                new SimpleGrantedAuthority("ROLE_" + user.role().toUpperCase())
                        );
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(user, null, authorities);
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    });
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            CurrentUserContext.clear();
            SecurityContextHolder.clearContext();
        }
    }
}
