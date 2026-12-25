package com.agentpay;

import java.time.Clock;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Fixed-window limiter backed by PostgreSQL so multiple app instances share the bucket. */
@Component
public class RateLimiter {
    private final int limit;
    private final Clock clock;
    private final JdbcClient db;

    @org.springframework.beans.factory.annotation.Autowired
    public RateLimiter(@org.springframework.beans.factory.annotation.Value("${agentpay.rate-limit-per-minute}") int limit,
                       JdbcClient db) {
        this(limit, Clock.systemUTC(), db);
    }

    RateLimiter(int limit, Clock clock) {
        this(limit, clock, null);
    }

    private RateLimiter(int limit, Clock clock, JdbcClient db) {
        if (limit < 1) throw new IllegalArgumentException("RATE_LIMIT_PER_MINUTE must be positive");
        this.limit = limit;
        this.clock = clock;
        this.db = db;
    }

    public boolean allow(String key) {
        if (db != null) return allowShared(key);
        long minute = Instant.now(clock).getEpochSecond() / 60;
        return allowLocal(key, minute);
    }

    private final java.util.concurrent.ConcurrentHashMap<String, Window> windows = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean allowLocal(String key, long minute) {
        Window window = windows.compute(key, (ignored, current) -> {
            if (current == null || current.minute() != minute) return new Window(minute, 1);
            return new Window(minute, current.count() + 1);
        });
        return window.count() <= limit;
    }

    private boolean allowShared(String key) {
        try {
            int count = db.sql("""
                    INSERT INTO rate_limit_buckets (bucket_key, window_start, request_count)
                    VALUES (?, date_trunc('minute', clock_timestamp()), 1)
                    ON CONFLICT (bucket_key) DO UPDATE SET
                      request_count = CASE
                        WHEN rate_limit_buckets.window_start < date_trunc('minute', clock_timestamp()) THEN 1
                        ELSE rate_limit_buckets.request_count + 1
                      END,
                      window_start = CASE
                        WHEN rate_limit_buckets.window_start < date_trunc('minute', clock_timestamp())
                        THEN date_trunc('minute', clock_timestamp())
                        ELSE rate_limit_buckets.window_start
                      END
                    RETURNING request_count
                    """).param(key).query(Integer.class).single();
            return count <= limit;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private record Window(long minute, int count) {
    }
}
