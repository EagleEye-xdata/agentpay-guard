package com.agentpay;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Two separate keys, so the agent can ask for payments but can never approve them. */
@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final String userKey;
    private final String agentKey;
    private final RateLimiter rateLimiter;
    private final AuthService auth;
    private final boolean demoMode;
    private final JdbcClient db;
    private final boolean requireRegisteredAgents;

    public WebConfig(@Value("${agentpay.user-key}") String userKey,
                     @Value("${agentpay.agent-key}") String agentKey,
                     @Value("${agentpay.user-key-hash}") String userKeyHash,
                     @Value("${agentpay.agent-key-hash}") String agentKeyHash,
                     @Value("${agentpay.signing-secret}") String secret,
                     @Value("${agentpay.demo-mode}") boolean demoMode,
                     @Value("${agentpay.require-registered-agents}") boolean requireRegisteredAgents,
                     RateLimiter rateLimiter,
                     AuthService auth,
                     JdbcClient db) {
        if (!demoMode && (userKeyHash.isBlank() || agentKeyHash.isBlank() || secret.isBlank()
                || secret.startsWith("demo-") || !isSha256(userKeyHash) || !isSha256(agentKeyHash))) {
            throw new IllegalStateException("Set USER_KEY_HASH, AGENT_KEY_HASH and non-demo SIGNING_SECRET when DEMO_MODE=false");
        }
        this.userKey = demoMode ? ApiKeyHash.sha256(userKey) : userKeyHash.toLowerCase();
        this.agentKey = demoMode ? ApiKeyHash.sha256(agentKey) : agentKeyHash.toLowerCase();
        this.rateLimiter = rateLimiter;
        this.auth = auth;
        this.demoMode = demoMode;
        this.db = db;
        this.requireRegisteredAgents = requireRegisteredAgents;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitCheck(rateLimiter)).addPathPatterns("/api/**");
        registry.addInterceptor(new CsrfCheck()).addPathPatterns("/api/**");
        registry.addInterceptor(new KeyCheck(agentKey, db, requireRegisteredAgents, demoMode)).addPathPatterns("/api/agent/**");
        registry.addInterceptor(new UserAccessCheck(userKey, auth, demoMode)).addPathPatterns("/api/**")
                .excludePathPatterns("/api/agent/**", "/api/auth/**");
    }

    record KeyCheck(String expectedHash, JdbcClient db, boolean requireRegisteredAgents, boolean demoMode) implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String given = request.getHeader("X-Api-Key");
            String agentId = request.getHeader("X-Agent-Id");
            boolean ok = false;
            if (given != null && agentId != null) {
                try {
                    UUID parsedId = UUID.fromString(agentId);
                    var agent = db.sql("SELECT owner_id, api_key_hash, scopes, active FROM agents WHERE id = ?")
                            .param(parsedId).query((rs, n) -> new AgentIdentity(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4))).optional();
                    ok = agent.isPresent() && agent.get().active()
                            && hasScope(agent.get().scopes(), "payments")
                            && MessageDigest.isEqual(ApiKeyHash.sha256(given).getBytes(StandardCharsets.UTF_8), agent.get().keyHash().getBytes(StandardCharsets.UTF_8));
                    if (ok) {
                        request.setAttribute("agentpay.agentId", agentId);
                        request.setAttribute("agentpay.agentOwnerId", agent.get().ownerId());
                    }
                } catch (IllegalArgumentException ignored) { ok = false; }
            }
            if (!ok && !requireRegisteredAgents && demoMode && given != null) {
                ok = MessageDigest.isEqual(ApiKeyHash.sha256(given).getBytes(StandardCharsets.UTF_8), expectedHash.getBytes(StandardCharsets.UTF_8));
            }
            if (!ok) response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return ok;
        }

        private static boolean hasScope(String scopes, String required) {
            return scopes != null && java.util.Arrays.stream(scopes.split(","))
                    .map(String::trim).anyMatch(required::equals);
        }

        record AgentIdentity(String ownerId, String keyHash, String scopes, boolean active) { }
    }

    record RateLimitCheck(RateLimiter limiter) implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String key = request.getHeader("X-Api-Key");
            if (key == null) key = request.getHeader("Authorization");
            if (key == null) key = "ip:" + request.getRemoteAddr();
            String bucket = request.getMethod() + ":" + request.getRequestURI() + ":" + ApiKeyHash.sha256(key);
            if (limiter.allow(bucket)) return true;
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            return false;
        }
    }

    record UserAccessCheck(String demoKeyHash, AuthService auth, boolean demoMode) implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String authorization = request.getHeader("Authorization");
            if (authorization != null && authorization.startsWith("Bearer ")) {
                String token = authorization.substring("Bearer ".length());
                var userId = auth.userId(token);
                if (userId.isPresent()) {
                    request.setAttribute("agentpay.userId", userId.get());
                    return true;
                }
            }
            if (demoMode) {
                String given = request.getHeader("X-Api-Key");
                if (given != null && MessageDigest.isEqual(ApiKeyHash.sha256(given).getBytes(StandardCharsets.UTF_8),
                        demoKeyHash.getBytes(StandardCharsets.UTF_8))) return true;
            }
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
    }

    private static boolean isSha256(String value) {
        return value.matches("[0-9a-fA-F]{64}");
    }

}
