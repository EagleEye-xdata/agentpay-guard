package com.agentpay;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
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

    public WebConfig(@Value("${agentpay.user-key}") String userKey,
                     @Value("${agentpay.agent-key}") String agentKey,
                     @Value("${agentpay.user-key-hash}") String userKeyHash,
                     @Value("${agentpay.agent-key-hash}") String agentKeyHash,
                     @Value("${agentpay.signing-secret}") String secret,
                     @Value("${agentpay.demo-mode}") boolean demoMode,
                     RateLimiter rateLimiter,
                     AuthService auth) {
        if (!demoMode && (userKeyHash.isBlank() || agentKeyHash.isBlank() || secret.isBlank()
                || secret.startsWith("demo-") || !isSha256(userKeyHash) || !isSha256(agentKeyHash))) {
            throw new IllegalStateException("Set USER_KEY_HASH, AGENT_KEY_HASH and non-demo SIGNING_SECRET when DEMO_MODE=false");
        }
        this.userKey = demoMode ? ApiKeyHash.sha256(userKey) : userKeyHash.toLowerCase();
        this.agentKey = demoMode ? ApiKeyHash.sha256(agentKey) : agentKeyHash.toLowerCase();
        this.rateLimiter = rateLimiter;
        this.auth = auth;
        this.demoMode = demoMode;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitCheck(rateLimiter)).addPathPatterns("/api/**");
        registry.addInterceptor(new CsrfCheck()).addPathPatterns("/api/**");
        registry.addInterceptor(new KeyCheck(agentKey)).addPathPatterns("/api/agent/**");
        registry.addInterceptor(new UserAccessCheck(userKey, auth, demoMode)).addPathPatterns("/api/**")
                .excludePathPatterns("/api/agent/**", "/api/auth/**");
    }

    record KeyCheck(String expectedHash) implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String given = request.getHeader("X-Api-Key");
            boolean ok = given != null && MessageDigest.isEqual(
                    ApiKeyHash.sha256(given).getBytes(StandardCharsets.UTF_8), expectedHash.getBytes(StandardCharsets.UTF_8));
            if (!ok) response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return ok;
        }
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
