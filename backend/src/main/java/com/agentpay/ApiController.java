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

    public ApiController(PaymentService payments, Ledger ledger, AuditLog audit, JdbcClient db,
                         @Value("${agentpay.demo-mode}") boolean demoMode) {
        this.payments = payments;
        this.ledger = ledger;
        this.audit = audit;
        this.db = db;
        this.demoMode = demoMode;
    }

    // ----- Agent -----

    @PostMapping("/agent/payments")
    PaymentService.Payment pay(@RequestBody PayRequest r) {
        return payments.pay(r.permissionToken(), r.idempotencyKey(), r.merchant(), r.item(), r.amountPaise());
    }

    @PostMapping("/agent/unguarded-payments")
    PaymentService.Payment payWithoutGuard(@RequestBody UnguardedRequest r) {
        if (!demoMode) throw new NoSuchElementException("Only available in demo mode");
        return payments.payWithoutGuard(r.accountId(), r.merchant(), r.amountPaise());
    }

    // ----- User -----

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    void openAccount(@RequestBody OpenRequest r) {
        payments.openAccount(r.id(), r.openingBalancePaise());
    }

    @GetMapping("/accounts")
    List<Ledger.Account> accounts() {
        return db.sql("SELECT id, kind, balance_paise FROM accounts ORDER BY id").query(Ledger.Account.class).list();
    }

    @PostMapping("/permissions")
    @ResponseStatus(HttpStatus.CREATED)
    PaymentService.Granted grant(@RequestBody GrantRequest r) {
        return payments.grant(r.accountId(), r.maxPerPaymentPaise(), r.maxTotalPaise(), r.askAbovePaise(),
                r.validSeconds(), r.merchants(), r.item());
    }

    @PostMapping("/permissions/{id}/revoke")
    void revoke(@PathVariable UUID id) {
        payments.revoke(id);
    }

    @GetMapping("/payments")
    List<PaymentService.Payment> list() {
        return db.sql("SELECT * FROM payments ORDER BY created_at DESC LIMIT 50")
                .query(PaymentService.Payment.class).list();
    }

    @PostMapping("/payments/{id}/decision")
    PaymentService.Payment decide(@PathVariable UUID id, @RequestBody DecisionRequest r) {
        return payments.decide(id, r.permissionToken(), r.approve());
    }

    @GetMapping("/audit")
    List<AuditLog.Row> auditRows() {
        return audit.latest();
    }

    @GetMapping("/checks")
    Map<String, Object> checks() {
        return Map.of("ledgerBalanced", ledger.isBalanced(), "firstDamagedAuditRow", audit.firstDamagedRow());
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

    record PayRequest(String permissionToken, String idempotencyKey, String merchant, String item, long amountPaise) {
    }

    record UnguardedRequest(String accountId, String merchant, long amountPaise) {
    }

    record OpenRequest(String id, long openingBalancePaise) {
    }

    record GrantRequest(String accountId, long maxPerPaymentPaise, long maxTotalPaise, long askAbovePaise,
                        long validSeconds, List<String> merchants, String item) {
    }

    record DecisionRequest(String permissionToken, boolean approve) {
    }
}
