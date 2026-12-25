package com.agentpay;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** A small process-local limiter for the demo; production should use a shared store. */
@Component
public class RateLimiter {
    private final int limit;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public RateLimiter(@org.springframework.beans.factory.annotation.Value("${agentpay.rate-limit-per-minute}") int limit) {
        this(limit, Clock.systemUTC());
    }

    RateLimiter(int limit, Clock clock) {
        if (limit < 1) throw new IllegalArgumentException("RATE_LIMIT_PER_MINUTE must be positive");
        this.limit = limit;
        this.clock = clock;
    }

    public boolean allow(String key) {
        long minute = Instant.now(clock).getEpochSecond() / 60;
        Window window = windows.compute(key, (ignored, current) -> {
            if (current == null || current.minute() != minute) return new Window(minute, new AtomicInteger(1));
            current.count().incrementAndGet();
            return current;
        });
        return window.count().get() <= limit;
    }

    private record Window(long minute, AtomicInteger count) {
    }
}
