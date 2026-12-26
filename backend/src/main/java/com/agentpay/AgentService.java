package com.agentpay;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registers individually scoped agent credentials; plaintext keys are returned once. */
@Service
public class AgentService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient db;

    public AgentService(JdbcClient db) {
        this.db = db;
    }

    @Transactional
    public Registered register(String ownerId, String name, List<String> scopes) {
        requireName(name);
        List<String> safeScopes = scopes == null || scopes.isEmpty() ? List.of("payments") : List.copyOf(scopes);
        requireScopes(safeScopes);
        UUID id = UUID.randomUUID();
        String key = "ag_" + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32));
        db.sql("INSERT INTO agents (id, owner_id, name, api_key_hash, scopes) VALUES (?, ?, ?, ?, ?)")
                .params(id, ownerId, name, ApiKeyHash.sha256(key), String.join(",", safeScopes)).update();
        return new Registered(id, name, safeScopes, key);
    }

    @Transactional
    public Registered rotate(UUID id, String ownerId) {
        AgentRow agent = owned(id, ownerId);
        String key = "ag_" + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32));
        db.sql("UPDATE agents SET api_key_hash = ? WHERE id = ?").params(ApiKeyHash.sha256(key), id).update();
        return new Registered(id, agent.name(), splitScopes(agent.scopes()), key);
    }

    public List<AgentRow> list(String ownerId) {
        return db.sql("SELECT id, name, scopes, active, created_at FROM agents WHERE owner_id = ? ORDER BY created_at DESC")
                .param(ownerId).query(AgentRow.class).list();
    }

    private AgentRow owned(UUID id, String ownerId) {
        return db.sql("SELECT id, name, scopes, active, created_at FROM agents WHERE id = ? AND owner_id = ?")
                .params(id, ownerId).query(AgentRow.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Agent is not owned by the current user"));
    }

    private static byte[] randomBytes(int size) { byte[] bytes = new byte[size]; RANDOM.nextBytes(bytes); return bytes; }
    private static void requireName(String name) { if (name == null || !name.matches("[a-z0-9-]{1,40}")) throw new IllegalArgumentException("Agent name must be 1-40 small letters, digits or dashes"); }
    private static void requireScopes(List<String> scopes) { if (scopes.stream().anyMatch(s -> s == null || !s.matches("[a-z0-9-]{1,40}"))) throw new IllegalArgumentException("Agent scopes are invalid"); }
    private static List<String> splitScopes(String scopes) {
        return scopes == null || scopes.isBlank() ? List.of() : List.of(scopes.split(","));
    }

    public record Registered(UUID id, String name, List<String> scopes, String apiKey) { }
    public record AgentRow(UUID id, String name, String scopes, boolean active, java.time.Instant createdAt) { }
}
