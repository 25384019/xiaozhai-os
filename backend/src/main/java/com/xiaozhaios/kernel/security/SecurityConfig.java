package com.xiaozhaios.kernel.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.web.ErrorResponse;
import com.xiaozhaios.kernel.web.TraceIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    /**
     * Fallback resolver used only before Worker-Core registers the DB-backed AuthSessionResolver.
     */
    @Bean
    @ConditionalOnMissingBean(TokenSessionResolver.class)
    public TokenSessionResolver fallbackTokenSessionResolver() {
        return tokenHash -> Optional.empty();
    }

    @Bean
    public BearerTokenAuthFilter bearerTokenAuthFilter(TokenSessionResolver tokenSessionResolver) {
        return new BearerTokenAuthFilter(tokenSessionResolver);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   BearerTokenAuthFilter bearerTokenAuthFilter,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/sys/health",
                                "/error"
                        ).permitAll()
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().permitAll()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            String traceId = TraceIdFilter.currentTraceId();
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setHeader(TraceIdFilter.HEADER_TRACE_ID, traceId);
                            ErrorResponse err = ErrorResponse.of(
                                    ErrorCode.UNAUTHORIZED.name(),
                                    ErrorCode.UNAUTHORIZED.getDefaultMessage(),
                                    traceId,
                                    false
                            );
                            response.getWriter().write(objectMapper.writeValueAsString(err));
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            String traceId = TraceIdFilter.currentTraceId();
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setHeader(TraceIdFilter.HEADER_TRACE_ID, traceId);
                            ErrorResponse err = ErrorResponse.of(
                                    ErrorCode.FORBIDDEN.name(),
                                    ErrorCode.FORBIDDEN.getDefaultMessage(),
                                    traceId,
                                    false
                            );
                            response.getWriter().write(objectMapper.writeValueAsString(err));
                        })
                )
                .addFilterBefore(bearerTokenAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
