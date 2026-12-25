package com.agentpay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private static final String NAME = "[a-z0-9-]{3,40}";
    private static final int MIN_PASSWORD_LENGTH = 12;
    private final JdbcClient db;
    private final PasswordHasher passwords = new PasswordHasher();
    private final SecureRandom random = new SecureRandom();

    public AuthService(JdbcClient db) {
        this.db = db;
    }

    @Transactional
    public void register(String username, String password) {
        require(username != null && username.matches(NAME), "Username must be 3-40 small letters, digits or dashes");
        require(password != null && password.length() >= MIN_PASSWORD_LENGTH, "Password must be at least 12 characters");
        String id = UUID.randomUUID().toString();
        try {
            db.sql("INSERT INTO users (id, username, password_hash) VALUES (?, ?, ?)")
                    .params(id, username, passwords.hash(password)).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new IllegalArgumentException("Username is already registered");
        }
    }

    @Transactional
    public String login(String username, String password) {
        User user = db.sql("SELECT id, username, password_hash, active FROM users WHERE username = ?")
                .param(username).query(User.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Invalid username or password"));
        require(user.active() && passwords.matches(password == null ? "" : password, user.passwordHash()),
                "Invalid username or password");
        byte[] token = new byte[32];
        random.nextBytes(token);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
        db.sql("INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)")
                .params(hashToken(raw), user.id(), Timestamp.from(Instant.now().plus(8, ChronoUnit.HOURS))).update();
        return raw;
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken != null) db.sql("UPDATE sessions SET revoked = TRUE WHERE token_hash = ?")
                .param(hashToken(rawToken)).update();
    }

    public Optional<String> userId(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return Optional.empty();
        return db.sql("SELECT user_id FROM sessions WHERE token_hash = ? AND revoked = FALSE AND expires_at > clock_timestamp()")
                .param(hashToken(rawToken)).query(String.class).optional();
    }

    private static String hashToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException("Session hashing is unavailable", e);
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    record User(String id, String username, String passwordHash, boolean active) {
    }
}
