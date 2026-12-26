package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(LocalRun.TemporaryDatabase.class)
class AgentServiceTest {
    @Autowired AgentService agents;
    @Autowired AuthService auth;
    @Autowired JdbcClient db;

    @Test
    void registersAndRotatesAHashedOwnerScopedCredential() {
        auth.register("agent-owner", "a-long-enough-password");
        String userId = auth.userId(auth.login("agent-owner", "a-long-enough-password")).orElseThrow();

        var first = agents.register(userId, "checkout-bot", List.of("payments"));
        assertThat(first.apiKey()).startsWith("ag_");
        assertThat(agents.list(userId)).extracting(AgentService.AgentRow::name).containsExactly("checkout-bot");
        String storedHash = db.sql("SELECT api_key_hash FROM agents WHERE id = ?").param(first.id()).query(String.class).single();
        assertThat(storedHash).isEqualTo(ApiKeyHash.sha256(first.apiKey())).doesNotContain(first.apiKey());

        var rotated = agents.rotate(first.id(), userId);
        assertThat(rotated.apiKey()).isNotEqualTo(first.apiKey());
        assertThat(db.sql("SELECT api_key_hash FROM agents WHERE id = ?").param(first.id()).query(String.class).single())
                .isEqualTo(ApiKeyHash.sha256(rotated.apiKey()));
    }

    @Test
    void cannotRotateAnotherUsersAgent() {
        auth.register("agent-owner-a", "a-long-enough-password");
        auth.register("agent-owner-b", "a-long-enough-password");
        String ownerA = auth.userId(auth.login("agent-owner-a", "a-long-enough-password")).orElseThrow();
        String ownerB = auth.userId(auth.login("agent-owner-b", "a-long-enough-password")).orElseThrow();
        var agent = agents.register(ownerA, "private-bot", List.of("payments"));

        assertThatThrownBy(() -> agents.rotate(agent.id(), ownerB))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not owned");
    }
}
