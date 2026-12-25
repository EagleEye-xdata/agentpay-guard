package com.agentpay;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Small unauthenticated liveness/readiness probe for container orchestration. */
@RestController
public class HealthController {
    private final JdbcClient db;

    public HealthController(JdbcClient db) {
        this.db = db;
    }

    @GetMapping("/health")
    Map<String, Object> health() {
        try {
            db.sql("SELECT 1").query(Integer.class).single();
            return Map.of("status", "UP", "database", "UP");
        } catch (RuntimeException e) {
            return Map.of("status", "DOWN", "database", "DOWN");
        }
    }
}
