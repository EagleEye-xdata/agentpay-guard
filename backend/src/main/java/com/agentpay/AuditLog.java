package com.agentpay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A log where each row stores a fingerprint (hash) of the row before it.
 * If someone edits an old row, its fingerprint no longer matches and verify() finds it.
 */
@Component
public class AuditLog {
    private static final String START = "0".repeat(64);
    private final JdbcClient db;

    public AuditLog(JdbcClient db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String event, String details) {
        add(event, details, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String event, String details, String ownerId) {
        // Only one transaction may add a row at a time, otherwise two rows could follow
        // the same parent. The lock is released when the transaction ends. 7001 is just an id.
        db.sql("SELECT pg_advisory_xact_lock(7001)").query((rs, n) -> 1).single();

        Row last = db.sql("SELECT * FROM audit_log ORDER BY seq DESC LIMIT 1").query(Row.class).optional().orElse(null);
        long seq = last == null ? 1 : last.seq() + 1;
        String prev = last == null ? START : last.hash();
        String now = Instant.now().toString();
        db.sql("INSERT INTO audit_log (seq, created_at, event, details, owner_id, prev_hash, hash) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(seq, now, event, details, ownerId, prev, hash(seq, now, event, details, prev)).update();
    }

    /** Returns the number of the first damaged row, or 0 if everything is fine. */
    public long firstDamagedRow() {
        String prev = START;
        long expected = 1;
        for (Row r : db.sql("SELECT * FROM audit_log ORDER BY seq").query(Row.class).list()) {
            boolean ok = r.seq() == expected && r.prevHash().equals(prev)
                    && r.hash().equals(hash(r.seq(), r.createdAt(), r.event(), r.details(), prev));
            if (!ok) return expected;
            prev = r.hash();
            expected++;
        }
        return 0;
    }

    public List<Row> latest() {
        return db.sql("SELECT * FROM audit_log ORDER BY seq DESC LIMIT 50").query(Row.class).list();
    }

    public List<Row> latest(String ownerId) {
        if (ownerId == null) return latest();
        return db.sql("SELECT * FROM audit_log WHERE owner_id = ? ORDER BY seq DESC LIMIT 50")
                .param(ownerId).query(Row.class).list();
    }

    private static String hash(long seq, String time, String event, String details, String prev) {
        try {
            String text = String.join("\n", Long.toString(seq), time, event, details, prev);
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record Row(long seq, String createdAt, String event, String details, String ownerId, String prevHash, String hash) {
    }
}
