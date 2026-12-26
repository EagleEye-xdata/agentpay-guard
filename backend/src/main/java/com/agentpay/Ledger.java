package com.agentpay;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Moves money. Every transfer writes two rows that add up to zero. */
@Component
public class Ledger {
    private final JdbcClient db;

    public Ledger(JdbcClient db) {
        this.db = db;
    }

    /**
     * Returns false if there isn't enough money. MANDATORY means this only runs
     * inside a caller's transaction, so either everything is saved or nothing is.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean transfer(UUID transferId, String from, String to, long amount) {
        if (amount <= 0) throw new IllegalArgumentException("Amount must be more than zero");
        if (from.equals(to)) throw new IllegalArgumentException("Cannot pay yourself");

        // FOR UPDATE locks both rows, so a second payment waits here until we finish.
        // ORDER BY id: everyone locks in the same order, which prevents deadlocks.
        Map<String, Account> locked = new HashMap<>();
        db.sql("SELECT id, kind, balance_paise, currency FROM accounts WHERE id IN (:from, :to) ORDER BY id FOR UPDATE")
                .param("from", from).param("to", to)
                .query((rs, n) -> new Account(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4)))
                .list().forEach(a -> locked.put(a.id(), a));
        if (locked.size() != 2) throw new IllegalArgumentException("Unknown account");

        Account payer = locked.get(from);
        Account payee = locked.get(to);
        if (!payer.currency().equals(payee.currency())) throw new IllegalArgumentException("Currency mismatch");
        if (!payer.kind().equals("BANK") && payer.balancePaise() < amount) return false;

        addEntry(transferId, from, -amount);
        addEntry(transferId, to, amount);
        return true;
    }

    private void addEntry(UUID transferId, String account, long amount) {
        db.sql("INSERT INTO ledger_entries (transfer_id, account_id, amount_paise) VALUES (?, ?, ?)")
                .params(transferId, account, amount).update();
        db.sql("UPDATE accounts SET balance_paise = balance_paise + ? WHERE id = ?")
                .params(amount, account).update();
    }

    /** True if the ledger sums to zero and every balance matches its own entries. */
    public boolean isBalanced() {
        return db.sql("""
                SELECT (SELECT COALESCE(SUM(amount_paise), 0) FROM ledger_entries) = 0
                   AND NOT EXISTS (
                       SELECT transfer_id
                       FROM ledger_entries l JOIN accounts a ON a.id = l.account_id
                       GROUP BY transfer_id
                       HAVING SUM(amount_paise) <> 0 OR COUNT(DISTINCT a.currency) <> 1)
                   AND NOT EXISTS (
                       SELECT 1 FROM accounts a
                       LEFT JOIN ledger_entries l ON l.account_id = a.id
                       GROUP BY a.id, a.balance_paise
                       HAVING a.balance_paise <> COALESCE(SUM(l.amount_paise), 0))
                """).query(Boolean.class).single();
    }

    public record Account(String id, String kind, long balancePaise, String currency) {
    }
}
