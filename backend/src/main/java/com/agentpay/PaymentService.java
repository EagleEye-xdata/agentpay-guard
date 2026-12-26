package com.agentpay;

import java.time.Instant;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Handles one payment request from start to finish. Read pay() first. */
@Service
public class PaymentService {
    private static final String NAME = "[a-z0-9-]{1,40}";
    private static final String KEY = "[A-Za-z0-9-]{1,80}";
    private static final String ITEM = "[a-z0-9-]{1,80}";
    private static final long MAX_MONEY_PAISE = 100_000_000_00L;
    private static final int MIN_HISTORY = 5;
    private static final ZoneId RISK_ZONE = ZoneId.of("Asia/Kolkata");

    private final JdbcClient db;
    private final PermissionSigner signer;
    private final RuleEngine rules;
    private final Ledger ledger;
    private final AuditLog audit;
    private final RiskModel riskModel;

    public PaymentService(JdbcClient db, PermissionSigner signer, RuleEngine rules, Ledger ledger, AuditLog audit,
                          RiskModel riskModel) {
        this.db = db;
        this.signer = signer;
        this.rules = rules;
        this.ledger = ledger;
        this.audit = audit;
        this.riskModel = riskModel;
    }

    // ---------- Called by the AI agent ----------

    @Transactional
    public Payment pay(String token, String key, String merchant, long amount) {
        return pay(token, key, merchant, "general", amount);
    }

    @Transactional
    public Payment pay(String token, String key, String merchant, String item, long amount) {
        return pay(token, key, merchant, item, "general", amount);
    }

    @Transactional
    public Payment pay(String token, String key, String merchant, String item, String category, long amount) {
        return pay(token, key, merchant, item, category, "INR", amount);
    }

    @Transactional
    public Payment pay(String token, String key, String merchant, String item, String category, String currency, long amount) {
        return pay(token, key, merchant, item, category, currency, amount, null);
    }

    @Transactional
    public Payment pay(String token, String key, String merchant, String item, String category, String currency,
                       long amount, String agentOwnerId) {
        require(token != null, "permissionToken is required");
        require(key != null && key.matches(KEY), "idempotencyKey must be 1-80 letters, digits or dashes");
        require(merchant != null && merchant.matches(NAME), "merchant is not a valid name");
        require(kindOf(merchant).equals("MERCHANT"), "Unknown merchant");
        require(item != null && item.matches(ITEM), "item is not a valid name");
        require(category != null && category.matches(ITEM), "category is not a valid name");
        require(currency != null && currency.matches("[A-Z]{3}"), "currency must be a 3-letter uppercase code");
        require(currencyOf(merchant).equals(currency), "Merchant currency does not match payment currency");
        require(amount > 0 && amount <= MAX_MONEY_PAISE, "amountPaise is outside the allowed range");

        // 1. Is the permission genuine?
        Optional<Permission> read = signer.readToken(token);
        if (read.isEmpty()) {
            return save(null, null, null, merchant, item, category, currency, amount, "BLOCKED", "Permission is fake or was edited");
        }
        Permission p = read.get();
        requireOwnedPermission(p.id(), agentOwnerId);

        // 2. Lock it. Payments using the same permission now go through one at a time.
        State state = lock(p.id());

        // 3. Seen this request before? Give the old answer and move no money.
        Optional<Payment> old = db.sql("SELECT * FROM payments WHERE permission_id = ? AND idempotency_key = ?")
                .params(p.id(), key).query(Payment.class).optional();
        if (old.isPresent()) {
            boolean same = old.get().merchant().equals(merchant) && old.get().item().equals(item)
                    && old.get().category().equals(category) && old.get().currency().equals(currency)
                    && old.get().amountPaise() == amount;
            require(same, "idempotencyKey was already used for a different payment");
            return old.get();
        }

        // 4. Check the rules.
        Usage usage = usage(p.id());
        List<String> broken = rules.brokenRules(p, state.spentPaise() + state.reservedPaise(), usage.dailySpent(), usage.monthlySpent(),
                state.revoked(), merchant, item, category, currency, amount, Instant.now());
        if (!broken.isEmpty()) {
            return save(p.id(), key, p.accountId(), merchant, item, category, currency, amount, "BLOCKED", String.join("; ", broken));
        }
        if (rules.needsUser(p, amount)) {
            reserve(p.id(), amount);
            return save(p.id(), key, p.accountId(), merchant, item, category, currency, amount, "PENDING", "Large payment: waiting for the user");
        }

        // 5. Rules passed, but an explainable risk signal can still ask the user.
        Optional<RiskModel.Risk> risk = checkRisk(p.accountId(), merchant, amount, Instant.now());
        if (risk.isPresent() && risk.get().askUser()) {
            reserve(p.id(), amount);
            return save(p.id(), key, p.accountId(), merchant, item, category, currency, amount, "PENDING",
                    "Unusual payment (risk " + Math.round(risk.get().score() * 100) + "%): " + risk.get().reasons());
        }

        // 6. Move the money.
        UUID id = UUID.randomUUID();
        if (!moveMoney(id, p, merchant, amount)) {
            return save(p.id(), key, p.accountId(), merchant, item, category, currency, amount, "BLOCKED", "Not enough balance");
        }
        return save(id, p.id(), key, p.accountId(), merchant, item, category, currency, amount, "APPROVED", "All rules passed", true);
    }

    // ---------- Called by the user ----------

    @Transactional
    public Granted grant(String accountId, long maxPerPayment, long maxTotal, long askAbove,
                         long validSeconds, List<String> merchants) {
        return grant(accountId, maxPerPayment, maxTotal, askAbove, validSeconds, merchants, "general");
    }

    @Transactional
    public Granted grant(String accountId, long maxPerPayment, long maxTotal, long askAbove,
                         long validSeconds, List<String> merchants, String item) {
        return grant(accountId, maxPerPayment, maxTotal, askAbove, validSeconds, merchants, item, null);
    }

    @Transactional
    public Granted grant(String accountId, long maxPerPayment, long maxTotal, long askAbove,
                         long validSeconds, List<String> merchants, String item, String ownerId) {
        return grant(accountId, maxPerPayment, maxTotal, askAbove, validSeconds, merchants, item,
                List.of("payments"), "general", ownerId);
    }

    @Transactional
    public Granted grant(String accountId, long maxPerPayment, long maxTotal, long askAbove,
                         long validSeconds, List<String> merchants, String item,
                         List<String> scopes, String category, String ownerId) {
        return grant(accountId, maxPerPayment, maxTotal, askAbove, validSeconds, merchants, item,
                scopes, category, "INR", ownerId);
    }

    @Transactional
    public Granted grant(String accountId, long maxPerPayment, long maxTotal, long askAbove,
                         long validSeconds, List<String> merchants, String item,
                         List<String> scopes, String category, String currency, String ownerId) {
        return grant(accountId, maxPerPayment, maxTotal, askAbove, validSeconds, merchants, item,
                scopes, category, currency, maxTotal, maxTotal, ownerId);
    }

    @Transactional
    public Granted grant(String accountId, long maxPerPayment, long maxTotal, long askAbove,
                         long validSeconds, List<String> merchants, String item,
                         List<String> scopes, String category, String currency,
                         long dailyLimit, long monthlyLimit, String ownerId) {
        require(maxPerPayment > 0 && maxPerPayment <= MAX_MONEY_PAISE
                && maxTotal > 0 && maxTotal <= MAX_MONEY_PAISE
                && askAbove >= 0 && askAbove <= MAX_MONEY_PAISE, "Limits are outside the allowed range");
        require(dailyLimit > 0 && dailyLimit <= maxTotal && monthlyLimit > 0 && monthlyLimit <= maxTotal,
                "Daily and monthly limits must be within the total budget");
        require(validSeconds > 0 && validSeconds <= 30L * 24 * 3600, "Permission can last at most 30 days");
        require(merchants != null && !merchants.isEmpty(), "Choose at least one merchant");
        require(item != null && item.matches(ITEM), "Item must be 1-80 small letters, digits or dashes");
        require(category != null && category.matches(ITEM), "Category must be 1-80 small letters, digits or dashes");
        require(currency != null && currency.matches("[A-Z]{3}"), "Currency must be a 3-letter uppercase code");
        require(scopes != null && !scopes.isEmpty() && scopes.stream().allMatch(s -> s != null && s.matches(ITEM)),
                "Scopes must contain at least one valid scope");
        require(kindOf(accountId).equals("USER"), "Unknown user account");
        requireOwnedAccount(accountId, ownerId);
        require(currencyOf(accountId).equals(currency), "Account currency does not match permission currency");
        for (String m : merchants) require(kindOf(m).equals("MERCHANT"), "Unknown merchant: " + m);
        for (String m : merchants) require(currencyOf(m).equals(currency), "Merchant currency does not match permission currency: " + m);

        Permission p = new Permission(UUID.randomUUID(), accountId, maxPerPayment, maxTotal, askAbove,
                Instant.now().plusSeconds(validSeconds), List.copyOf(merchants), item, List.copyOf(scopes), category,
                currency, dailyLimit, monthlyLimit);
        db.sql("INSERT INTO permissions (id, account_id) VALUES (?, ?)").params(p.id(), accountId).update();
        audit.add("PERMISSION_CREATED", "id=" + p.id() + " account=" + accountId + " merchants=" + merchants
                + " maxPerPayment=" + maxPerPayment + " maxTotal=" + maxTotal, ownerId);
        return new Granted(p.id(), signer.createToken(p));
    }

    @Transactional
    public void revoke(UUID permissionId) {
        revoke(permissionId, null);
    }

    @Transactional
    public void revoke(UUID permissionId, String ownerId) {
        requireOwnedPermission(permissionId, ownerId);
        lock(permissionId);
        db.sql("UPDATE permissions SET revoked = TRUE WHERE id = ?").param(permissionId).update();
        audit.add("PERMISSION_REVOKED", "id=" + permissionId, ownerId);
    }

    /** The user says yes or no to a PENDING payment. A yes still has to obey every limit. */
    @Transactional
    public Payment decide(UUID paymentId, String token, boolean approve) {
        return decide(paymentId, token, approve, null);
    }

    @Transactional
    public Payment decide(UUID paymentId, String token, boolean approve, String ownerId) {
        Permission p = signer.readToken(token == null ? "" : token)
                .orElseThrow(() -> new IllegalArgumentException("Permission is fake or was edited"));
        requireOwnedPermission(p.id(), ownerId);
        Payment pay = paymentForUpdate(paymentId);
        require(pay.permissionId() != null && pay.permissionId().equals(p.id()), "Payment not found for this permission");
        State state = lock(p.id());
        require(pay.status().equals("PENDING"), "Payment was already decided");

        String status = "BLOCKED";
        String reason = "Rejected by the user";
        if (approve) {
            Usage usage = usage(p.id(), paymentId);
            List<String> broken = rules.brokenRules(p, state.spentPaise() + state.reservedPaise() - pay.amountPaise(), usage.dailySpent(), usage.monthlySpent(),
                state.revoked(), pay.merchant(), pay.item(), pay.category(), pay.currency(), pay.amountPaise(), Instant.now());
            if (!broken.isEmpty()) {
                reason = String.join("; ", broken);
            } else if (!moveMoney(paymentId, p, pay.merchant(), pay.amountPaise())) {
                reason = "Not enough balance";
            } else {
                releaseReservation(p.id(), pay.amountPaise());
                status = "APPROVED";
                reason = "Approved by the user";
            }
        }
        if (!approve || !status.equals("APPROVED")) releaseReservation(p.id(), pay.amountPaise());
        db.sql("UPDATE payments SET status = ?, reason = ? WHERE id = ?").params(status, reason, paymentId).update();
        audit.add("PAYMENT_" + status, "id=" + paymentId + " reason=" + reason, ownerId);
        return db.sql("SELECT * FROM payments WHERE id = ?").param(paymentId).query(Payment.class).single();
    }

    @Transactional
    public Payment cancel(UUID paymentId, String ownerId) {
        Payment payment = paymentForUpdate(paymentId);
        requireOwnedAccount(payment.accountId(), ownerId);
        require(payment.status().equals("PENDING"), "Only pending payments can be cancelled");
        if (payment.permissionId() != null) {
            State state = lock(payment.permissionId());
            releaseReservation(payment.permissionId(), payment.amountPaise());
        }
        db.sql("UPDATE payments SET status = 'CANCELLED', reason = 'Cancelled by the user' WHERE id = ?")
                .param(paymentId).update();
        audit.add("PAYMENT_CANCELLED", "id=" + paymentId, ownerOf(payment.accountId()));
        return paymentForUpdate(paymentId);
    }

    @Transactional
    public Payment refund(UUID paymentId, String ownerId) {
        Payment payment = paymentForUpdate(paymentId);
        requireOwnedAccount(payment.accountId(), ownerId);
        require(payment.status().equals("APPROVED"), "Only approved payments can be refunded");
        UUID transferId = UUID.randomUUID();
        require(ledger.transfer(transferId, payment.merchant(), payment.accountId(), payment.amountPaise()),
                "Merchant has insufficient balance for the refund");
        db.sql("UPDATE payments SET status = 'REFUNDED', reason = 'Refunded by the user' WHERE id = ?")
                .param(paymentId).update();
        audit.add("PAYMENT_REFUNDED", "id=" + paymentId + " transfer=" + transferId, ownerOf(payment.accountId()));
        return paymentForUpdate(paymentId);
    }

    @Transactional
    public void openAccount(String id, long openingBalance) {
        openAccount(id, openingBalance, null);
    }

    @Transactional
    public void openAccount(String id, long openingBalance, String ownerId) {
        openAccount(id, openingBalance, "INR", ownerId);
    }

    @Transactional
    public void openAccount(String id, long openingBalance, String currency, String ownerId) {
        require(id != null && id.matches(NAME), "Account id must be 1-40 small letters, digits or dashes");
        require(currency != null && currency.matches("[A-Z]{3}"), "Currency must be a 3-letter uppercase code");
        require(openingBalance > 0 && openingBalance <= 100_000_000_00L, "Opening balance is out of range");
        int added = db.sql("INSERT INTO accounts (id, kind, owner_id, currency) VALUES (?, 'USER', ?, ?) ON CONFLICT DO NOTHING")
                .params(id, ownerId, currency).update();
        require(added == 1, "Account already exists");
        String sourceBank = currency.equals("INR") ? "bank" : "bank-" + currency.toLowerCase();
        db.sql("INSERT INTO accounts (id, kind, currency) VALUES (?, 'BANK', ?) ON CONFLICT DO NOTHING")
                .params(sourceBank, currency).update();
        ledger.transfer(UUID.randomUUID(), sourceBank, id, openingBalance);
        audit.add("ACCOUNT_OPENED", "id=" + id + " openingBalance=" + openingBalance, ownerId);
    }

    // ---------- Only for the "without guard" comparison ----------

    /** What many quick demos do: trust the agent and check only the balance. */
    @Transactional
    public Payment payWithoutGuard(String accountId, String merchant, long amount) {
        require(kindOf(accountId).equals("USER"), "Unknown user account");
        require(kindOf(merchant).equals("MERCHANT"), "Unknown merchant");
        UUID id = UUID.randomUUID();
        boolean paid = ledger.transfer(id, accountId, merchant, amount);
        return save(id, null, null, accountId, merchant, "general", "general", "INR", amount, paid ? "APPROVED" : "BLOCKED",
                paid ? "NO GUARD: only the balance was checked" : "Not enough balance", false);
    }

    // ---------- Helpers ----------

    private boolean moveMoney(UUID id, Permission p, String merchant, long amount) {
        if (!ledger.transfer(id, p.accountId(), merchant, amount)) return false;
        db.sql("UPDATE permissions SET spent_paise = spent_paise + ? WHERE id = ?").params(amount, p.id()).update();
        return true;
    }

    private State lock(UUID permissionId) {
        return db.sql("SELECT spent_paise, reserved_paise, revoked FROM permissions WHERE id = ? FOR UPDATE")
                .param(permissionId).query(State.class).optional()
                .orElseThrow(() -> new NoSuchElementException("Permission not found"));
    }

    private void reserve(UUID permissionId, long amount) {
        db.sql("UPDATE permissions SET reserved_paise = reserved_paise + ? WHERE id = ?")
                .params(amount, permissionId).update();
    }

    private void releaseReservation(UUID permissionId, long amount) {
        int updated = db.sql("UPDATE permissions SET reserved_paise = reserved_paise - ? WHERE id = ? AND reserved_paise >= ?")
                .params(amount, permissionId, amount).update();
        require(updated == 1, "Payment reservation is inconsistent");
    }

    private String kindOf(String accountId) {
        return db.sql("SELECT kind FROM accounts WHERE id = ?").param(accountId).query(String.class).optional().orElse("");
    }

    private String currencyOf(String accountId) {
        return db.sql("SELECT currency FROM accounts WHERE id = ?").param(accountId).query(String.class).optional().orElse("");
    }

    private void requireOwnedAccount(String accountId, String ownerId) {
        if (ownerId == null) return;
        boolean owned = db.sql("SELECT EXISTS (SELECT 1 FROM accounts WHERE id = ? AND owner_id = ?)")
                .params(accountId, ownerId).query(Boolean.class).single();
        require(owned, "Account is not owned by the current user");
    }

    private void requireOwnedPermission(UUID permissionId, String ownerId) {
        if (ownerId == null) return;
        boolean owned = db.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM permissions p JOIN accounts a ON a.id = p.account_id
                    WHERE p.id = ? AND a.owner_id = ?
                )""").params(permissionId, ownerId).query(Boolean.class).single();
        require(owned, "Permission is not owned by the current user");
    }

    private String ownerOf(String accountId) {
        return db.sql("SELECT owner_id FROM accounts WHERE id = ?").param(accountId).query(String.class).optional().orElse(null);
    }

    private Payment paymentForUpdate(UUID paymentId) {
        return db.sql("SELECT * FROM payments WHERE id = ? FOR UPDATE").param(paymentId).query(Payment.class).optional()
                .orElseThrow(() -> new NoSuchElementException("Payment not found"));
    }

    private Usage usage(UUID permissionId) {
        return usage(permissionId, null);
    }

    private Usage usage(UUID permissionId, UUID excludePaymentId) {
        String exclusion = excludePaymentId == null ? "" : " AND id <> ? ";
        long daily = db.sql("""
                SELECT COALESCE(SUM(amount_paise), 0) FROM payments
                WHERE permission_id = ? AND status IN ('APPROVED', 'PENDING')
                  AND created_at >= date_trunc('day', clock_timestamp())""" + exclusion)
                .params(excludePaymentId == null ? new Object[]{permissionId} : new Object[]{permissionId, excludePaymentId}).query(Long.class).single();
        long monthly = db.sql("""
                SELECT COALESCE(SUM(amount_paise), 0) FROM payments
                WHERE permission_id = ? AND status IN ('APPROVED', 'PENDING')
                  AND created_at >= date_trunc('month', clock_timestamp())""" + exclusion)
                .params(excludePaymentId == null ? new Object[]{permissionId} : new Object[]{permissionId, excludePaymentId}).query(Long.class).single();
        return new Usage(daily, monthly);
    }

    /** Empty until there is enough history to make a useful comparison. */
    private Optional<RiskModel.Risk> checkRisk(String accountId, String merchant, long amountPaise, Instant now) {
        History history = db.sql("""
                SELECT count(*) AS payments,
                       COALESCE(avg(amount_paise), 0)::float8 AS usual_paise,
                       count(*) FILTER (WHERE merchant = ?) AS at_this_shop,
                       count(*) FILTER (WHERE created_at > ?) AS recent
                FROM payments
                WHERE account_id = ? AND status = 'APPROVED' AND guarded
                  AND created_at > ?
                """).params(merchant, java.sql.Timestamp.from(now.minus(Duration.ofMinutes(10))), accountId,
                java.sql.Timestamp.from(now.minus(Duration.ofDays(90))))
                .query(History.class).single();
        if (history.payments() < MIN_HISTORY) return Optional.empty();
        return Optional.of(riskModel.score(amountPaise / 100.0, history.usualPaise() / 100.0,
                history.atThisShop() == 0, history.recent(), now.atZone(RISK_ZONE).getHour()));
    }

    private Payment save(UUID permissionId, String key, String account, String merchant, String item, String category, String currency, long amount,
                         String status, String reason) {
        return save(UUID.randomUUID(), permissionId, key, account, merchant, item, category, currency, amount, status, reason, true);
    }

    private Payment save(UUID id, UUID permissionId, String key, String account, String merchant, String item, String category, String currency, long amount,
                         String status, String reason, boolean guarded) {
        db.sql("""
                INSERT INTO payments (id, permission_id, idempotency_key, account_id, merchant, item, category, currency, amount_paise,
                                      status, reason, guarded)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, permissionId, key, account, merchant, item, category, currency, amount, status, reason, guarded).update();
        audit.add("PAYMENT_" + status, "id=" + id + " merchant=" + merchant + " item=" + item + " category=" + category + " amount=" + amount + " reason=" + reason,
                account == null ? null : ownerOf(account));
        return db.sql("SELECT * FROM payments WHERE id = ?").param(id).query(Payment.class).single();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    record State(long spentPaise, long reservedPaise, boolean revoked) {
    }

    record Usage(long dailySpent, long monthlySpent) {
    }

    record History(long payments, double usualPaise, long atThisShop, long recent) {
    }

    public record Granted(UUID permissionId, String permissionToken) {
    }

        public record Payment(UUID id, UUID permissionId, String accountId, String merchant, String item, String category, String currency, long amountPaise,
                          String status, String reason, boolean guarded, Instant createdAt) {
    }
}
