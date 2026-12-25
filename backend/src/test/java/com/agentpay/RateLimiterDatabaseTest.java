package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** Verifies the production limiter path uses the shared PostgreSQL bucket. */
@SpringBootTest
@Import(LocalRun.TemporaryDatabase.class)
@TestPropertySource(properties = "agentpay.rate-limit-per-minute=3")
class RateLimiterDatabaseTest {
    @Autowired RateLimiter limiter;

    @Test
    void sharedBucketEnforcesConfiguredWindowLimit() {
        String key = "integration-" + UUID.randomUUID();

        assertThat(limiter.allow(key)).isTrue();
        assertThat(limiter.allow(key)).isTrue();
        assertThat(limiter.allow(key)).isTrue();
        assertThat(limiter.allow(key)).isFalse();
    }
}
