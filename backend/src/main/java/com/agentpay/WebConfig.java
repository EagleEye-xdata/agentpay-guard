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

    public WebConfig(@Value("${agentpay.user-key}") String userKey,
                     @Value("${agentpay.agent-key}") String agentKey,
                     @Value("${agentpay.signing-secret}") String secret,
                     @Value("${agentpay.demo-mode}") boolean demoMode) {
        if (!demoMode && (userKey.isBlank() || agentKey.isBlank() || secret.isBlank()
                || userKey.startsWith("demo-") || agentKey.startsWith("demo-") || secret.startsWith("demo-"))) {
            throw new IllegalStateException("Set non-demo USER_KEY, AGENT_KEY and SIGNING_SECRET when DEMO_MODE=false");
        }
        this.userKey = userKey;
        this.agentKey = agentKey;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new KeyCheck(agentKey)).addPathPatterns("/api/agent/**");
        registry.addInterceptor(new KeyCheck(userKey)).addPathPatterns("/api/**").excludePathPatterns("/api/agent/**");
    }

    record KeyCheck(String expected) implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String given = request.getHeader("X-Api-Key");
            boolean ok = given != null && MessageDigest.isEqual(
                    given.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
            if (!ok) response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return ok;
        }
    }
}
