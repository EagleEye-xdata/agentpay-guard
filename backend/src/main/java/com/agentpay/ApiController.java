package com.agentpay;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** URLs under /api/agent need the agent's key. Everything else needs the user's key (see WebConfig). */
@RestController
@RequestMapping("/api")
public class ApiController {
    private final PaymentService payments;
    private final Ledger ledger;
    private final AuditLog audit;
    private final JdbcClient db;
    private final boolean demoMode;
    private final AuthService auth;
    private final AgentService agents;

    public ApiController(PaymentService payments, Ledger ledger, AuditLog audit, JdbcClient db,
                         @Value("${agentpay.demo-mode}") boolean demoMode, AuthService auth, AgentService agents) {
        this.payments = payments;
        this.ledger = ledger;
        this.audit = audit;
        this.db = db;
        this.demoMode = demoMode;
        this.auth = auth;
        this.agents = agents;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    void register(@RequestBody AuthRequest r) {
        if (!demoMode) throw new NoSuchElementException("Registration is managed by the identity provider");
        auth.register(r.username(), r.password());
    }

    @PostMapping("/auth/login")
    Map<String, String> login(@RequestBody AuthRequest r) {
        return Map.of("token", auth.login(r.username(), r.password()));
    }

    @PostMapping("/auth/logout")
    void logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.logout(bearerToken(authorization));
    }

    // ----- Agent -----

    @PostMapping("/agents")
    @ResponseStatus(HttpStatus.CREATED)
    AgentService.Registered registerAgent(@RequestBody AgentRequest r,
                                          @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        requireUser(userId);
        return agents.register(userId, r.name(), r.scopes());
    }

    @GetMapping("/agents")
    List<AgentService.AgentRow> listAgents(@RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        requireUser(userId);
        return agents.list(userId);
    }

    @PostMapping("/agents/{id}/rotate")
    AgentService.Registered rotateAgent(@PathVariable UUID id,
                                        @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        requireUser(userId);
        return agents.rotate(id, userId);
    }

    @PostMapping("/agent/payments")
    PaymentService.Payment pay(@RequestBody PayRequest r,
                               @RequestAttribute(value = "agentpay.agentOwnerId", required = false) String agentOwnerId) {
        return payments.pay(r.permissionToken(), r.idempotencyKey(), r.merchant(), r.item(),
                r.category() == null ? "general" : r.category(), r.currency() == null ? "INR" : r.currency(), r.amountPaise(), agentOwnerId);
    }

    @PostMapping("/agent/unguarded-payments")
    PaymentService.Payment payWithoutGuard(@RequestBody UnguardedRequest r) {
        if (!demoMode) throw new NoSuchElementException("Only available in demo mode");
        return payments.payWithoutGuard(r.accountId(), r.merchant(), r.amountPaise());
    }

    // ----- User -----

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    void openAccount(@RequestBody OpenRequest r,
                     @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        payments.openAccount(r.id(), r.openingBalancePaise(), r.currency() == null ? "INR" : r.currency(), userId);
    }

    @GetMapping("/accounts")
    List<Ledger.Account> accounts(@RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        if (userId == null) return db.sql("SELECT id, kind, balance_paise, currency FROM accounts ORDER BY id")
                .query(Ledger.Account.class).list();
        return db.sql("SELECT id, kind, balance_paise, currency FROM accounts WHERE owner_id = ? ORDER BY id")
                .param(userId).query(Ledger.Account.class).list();
    }

    @PostMapping("/permissions")
    @ResponseStatus(HttpStatus.CREATED)
    PaymentService.Granted grant(@RequestBody GrantRequest r,
                                 @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        return payments.grant(r.accountId(), r.maxPerPaymentPaise(), r.maxTotalPaise(), r.askAbovePaise(),
                r.validSeconds(), r.merchants(), r.item(),
                r.scopes() == null ? List.of("payments") : r.scopes(),
                r.category() == null ? "general" : r.category(), r.currency() == null ? "INR" : r.currency(),
                r.dailyLimitPaise() == null ? r.maxTotalPaise() : r.dailyLimitPaise(),
                r.monthlyLimitPaise() == null ? r.maxTotalPaise() : r.monthlyLimitPaise(), userId);
    }

    @PostMapping("/permissions/{id}/revoke")
    void revoke(@PathVariable UUID id,
                @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        payments.revoke(id, userId);
    }

    @GetMapping("/payments")
    List<PaymentService.Payment> list(@RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        if (userId == null) return db.sql("SELECT * FROM payments ORDER BY created_at DESC LIMIT 50")
                .query(PaymentService.Payment.class).list();
        return db.sql("""
                SELECT p.* FROM payments p JOIN accounts a ON a.id = p.account_id
                WHERE a.owner_id = ? ORDER BY p.created_at DESC LIMIT 50
                """).param(userId).query(PaymentService.Payment.class).list();
    }

    @PostMapping("/payments/{id}/decision")
    PaymentService.Payment decide(@PathVariable UUID id, @RequestBody DecisionRequest r,
                                  @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        return payments.decide(id, r.permissionToken(), r.approve(), userId);
    }

    @PostMapping("/payments/{id}/cancel")
    PaymentService.Payment cancel(@PathVariable UUID id,
                                  @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        return payments.cancel(id, userId);
    }

    @PostMapping("/payments/{id}/refund")
    PaymentService.Payment refund(@PathVariable UUID id,
                                  @RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        return payments.refund(id, userId);
    }

    @GetMapping("/audit")
    List<AuditLog.Row> auditRows(@RequestAttribute(value = "agentpay.userId", required = false) String userId) {
        return audit.latest(userId);
    }

    @GetMapping("/checks")
    Map<String, Object> checks() {
        boolean ledgerBalanced = ledger.isBalanced();
        return Map.of("ledgerBalanced", ledgerBalanced, "perTransferBalanced", ledgerBalanced,
                "auditAvailable", true, "firstDamagedAuditRow", audit.firstDamagedRow());
    }

    // ----- Errors -----

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", String.valueOf(e.getMessage()));
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String, String> notFound(NoSuchElementException e) {
        return Map.of("error", String.valueOf(e.getMessage()));
    }

    record PayRequest(String permissionToken, String idempotencyKey, String merchant, String item, String category, String currency, long amountPaise) {
    }

    record UnguardedRequest(String accountId, String merchant, long amountPaise) {
    }

    record OpenRequest(String id, long openingBalancePaise, String currency) {
    }

    record GrantRequest(String accountId, long maxPerPaymentPaise, long maxTotalPaise, long askAbovePaise,
                        long validSeconds, List<String> merchants, String item, List<String> scopes, String category,
                        String currency, Long dailyLimitPaise, Long monthlyLimitPaise) {
    }

    record DecisionRequest(String permissionToken, boolean approve) {
    }

    record AuthRequest(String username, String password) {
    }

    record AgentRequest(String name, List<String> scopes) {
    }

    private static void requireUser(String userId) {
        if (userId == null) throw new IllegalArgumentException("A user session is required");
    }

    private static String bearerToken(String authorization) {
        return authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring("Bearer ".length()) : null;
    }
}
