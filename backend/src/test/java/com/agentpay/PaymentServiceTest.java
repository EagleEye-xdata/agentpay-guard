package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Runs against a real PostgreSQL, because locks can't be tested properly with a fake one. */
@SpringBootTest
@Import(LocalRun.TemporaryDatabase.class)
class PaymentServiceTest {
    @Autowired PaymentService service;
    @Autowired Ledger ledger;
    @Autowired AuditLog audit;
    @Autowired JdbcClient db;
    @Autowired AuthService auth;
    private String account;

    @BeforeEach
    void openAccount() {
        account = "t-" + UUID.randomUUID().toString().substring(0, 8);
        service.openAccount(account, 10_000);
    }

    @AfterEach
    void booksAreAlwaysCorrect() {
        assertThat(ledger.isBalanced()).isTrue();
        assertThat(audit.firstDamagedRow()).isZero();
    }

    private PaymentService.Granted grant(long each, long total, long askAbove) {
        return service.grant(account, each, total, askAbove, 600, List.of("freshkart"));
    }

    private long balance() {
        return db.sql("SELECT balance_paise FROM accounts WHERE id = ?").param(account).query(Long.class).single();
    }

    @Test
    void sameRequestTwiceChargesOnce() {
        String token = grant(2000, 5000, 5000).permissionToken();
        var first = service.pay(token, "order-1", "freshkart", 500);
        var second = service.pay(token, "order-1", "freshkart", 500);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(balance()).isEqualTo(9500);
        assertThatThrownBy(() -> service.pay(token, "order-1", "freshkart", 900)).hasMessageContaining("already used");
    }

    @Test
    void tenPaymentsAtOnceCannotBreakTheBudget() throws Exception {
        String token = grant(2000, 5000, 5000).permissionToken();
        var results = atOnce(10, i -> service.pay(token, "k" + i, "freshkart", 1400));
        assertThat(results).filteredOn(p -> p.status().equals("APPROVED")).hasSize(3);
        assertThat(balance()).isEqualTo(10_000 - 3 * 1400);
    }

    @Test
    void sameRequestSentTenTimesAtOnceChargesOnce() throws Exception {
        String token = grant(2000, 5000, 5000).permissionToken();
        var results = atOnce(10, i -> service.pay(token, "same", "freshkart", 1400));
        assertThat(results).extracting(PaymentService.Payment::id).containsOnly(results.get(0).id());
        assertThat(balance()).isEqualTo(8600);
    }

    @Test
    void twoPermissionsCannotOverspendOneBalance() throws Exception {
        String a = grant(9000, 9000, 9000).permissionToken();
        String b = grant(9000, 9000, 9000).permissionToken();
        var results = atOnce(2, i -> service.pay(i == 0 ? a : b, "k", "freshkart", 9000));
        assertThat(results).extracting(PaymentService.Payment::status).containsExactlyInAnyOrder("APPROVED", "BLOCKED");
        assertThat(balance()).isEqualTo(1000);
    }

    @Test
    void editedTokenIsBlocked() {
        String token = grant(2000, 5000, 5000).permissionToken();
        String edited = (token.charAt(0) == 'A' ? "B" : "A") + token.substring(1);
        assertThat(service.pay(edited, "k", "freshkart", 100).reason()).contains("fake or was edited");
        assertThat(balance()).isEqualTo(10_000);
    }

    @Test
    void userApprovalStillObeysTheLimits() {
        var g = grant(4000, 5000, 1500);
        var one = service.pay(g.permissionToken(), "a", "freshkart", 3000);
        var two = service.pay(g.permissionToken(), "b", "freshkart", 3000);
        assertThat(one.status()).isEqualTo("PENDING");
        assertThat(two.status()).isEqualTo("BLOCKED");
        assertThat(two.reason()).contains("budget");
        assertThat(balance()).isEqualTo(10_000);
        assertThat(service.decide(one.id(), g.permissionToken(), true).status()).isEqualTo("APPROVED");
        assertThat(balance()).isEqualTo(7000);
        assertThatThrownBy(() -> service.decide(one.id(), g.permissionToken(), true)).hasMessageContaining("already");
    }

    @Test
    void registeredAgentCannotSpendAnotherUsersPermission() {
        String ownerA = "owner-a-" + UUID.randomUUID().toString().substring(0, 8);
        String ownerB = "owner-b-" + UUID.randomUUID().toString().substring(0, 8);
        auth.register(ownerA, "a-long-enough-password");
        auth.register(ownerB, "a-long-enough-password");
        String ownerAId = auth.userId(auth.login(ownerA, "a-long-enough-password")).orElseThrow();
        String ownerBId = auth.userId(auth.login(ownerB, "a-long-enough-password")).orElseThrow();
        String accountId = "owned-" + UUID.randomUUID().toString().substring(0, 8);
        service.openAccount(accountId, 10_000, "INR", ownerAId);
        String token = service.grant(accountId, 2_000, 5_000, 5_000, 3600, List.of("freshkart"),
                "general", List.of("payments"), "general", "INR", ownerAId).permissionToken();

        assertThatThrownBy(() -> service.pay(token, "cross-owner", "freshkart", "general", "general", "INR", 100, ownerBId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not owned");
    }

    @Test
    void auditOwnerMetadataIsCoveredByTheHash() {
        auth.register("audit-owner-" + UUID.randomUUID().toString().substring(0, 8), "a-long-enough-password");
        long seq = db.sql("SELECT max(seq) FROM audit_log").query(Long.class).single();
        String original = db.sql("SELECT owner_id FROM audit_log WHERE seq = ?").param(seq).query(String.class).optional().orElse(null);
        db.sql("UPDATE audit_log SET owner_id = (SELECT id FROM users LIMIT 1) WHERE seq = ?").param(seq).update();
        assertThat(audit.firstDamagedRow()).isEqualTo(seq);
        db.sql("UPDATE audit_log SET owner_id = ? WHERE seq = ?").params(original, seq).update();
        assertThat(audit.firstDamagedRow()).isZero();
    }

    @Test
    void cancelledPermissionStopsWorking() {
        var g = grant(2000, 5000, 5000);
        service.revoke(g.permissionId());
        assertThat(service.pay(g.permissionToken(), "k", "freshkart", 100).status()).isEqualTo("BLOCKED");
    }

    @Test
    void approvedPaymentCanBeRefundedThroughTheLedger() {
        var payment = service.pay(grant(2000, 5000, 5000).permissionToken(), "refund-1", "freshkart", 500);
        assertThat(payment.status()).isEqualTo("APPROVED");
        assertThat(service.refund(payment.id(), null).status()).isEqualTo("REFUNDED");
        assertThat(balance()).isEqualTo(10_000);
        assertThatThrownBy(() -> service.refund(payment.id(), null)).hasMessageContaining("Only approved");
    }

    @Test
    void pendingPaymentCanBeCancelledWithoutMovingMoney() {
        var payment = service.pay(grant(2000, 5000, 1500).permissionToken(), "cancel-1", "freshkart", 1800);
        assertThat(payment.status()).isEqualTo("PENDING");
        assertThat(service.cancel(payment.id(), null).status()).isEqualTo("CANCELLED");
        assertThat(balance()).isEqualTo(10_000);
        assertThatThrownBy(() -> service.cancel(payment.id(), null)).hasMessageContaining("Only pending");
    }

    @Test
    @Transactional
    void ledgerRejectsTransfersAcrossCurrencies() {
        String usdAccount = "usd-" + UUID.randomUUID().toString().substring(0, 8);
        service.openAccount(usdAccount, 1000, "USD", null);
        assertThat(db.sql("SELECT currency FROM accounts WHERE id = ?").param(usdAccount).query(String.class).single())
                .isEqualTo("USD");
        assertThatThrownBy(() -> ledger.transfer(UUID.randomUUID(), account, usdAccount, 100))
                .hasMessageContaining("Currency mismatch");
    }

    @Test
    void wrongItemAtAllowedMerchantIsBlocked() {
        var g = service.grant(account, 2000, 5000, 5000, 600, List.of("freshkart"), "laptop-stand");
        var payment = service.pay(g.permissionToken(), "wrong-item", "freshkart", "phone-case", 100);
        assertThat(payment.status()).isEqualTo("BLOCKED");
        assertThat(payment.reason()).contains("not allowed");
        assertThat(balance()).isEqualTo(10_000);
    }

    @Test
    void unusualAllowedPaymentIsSentForUserReview() {
        var g = service.grant(account, 5000, 9000, 9000, 600, List.of("freshkart"));
        for (int i = 0; i < 5; i++) {
            assertThat(service.pay(g.permissionToken(), "history-" + i, "freshkart", 450).status())
                    .isEqualTo("APPROVED");
        }

        var unusual = service.pay(g.permissionToken(), "unusual", "freshkart", 2000);
        assertThat(unusual.status()).isEqualTo("PENDING");
        assertThat(unusual.reason()).contains("Unusual payment");
        assertThat(balance()).isEqualTo(7_750);
    }

    @Test
    void malformedMoneyIsRejectedBeforeAPaymentIsSaved() {
        String token = grant(2000, 5000, 5000).permissionToken();
        assertThatThrownBy(() -> service.pay(token, "negative", "freshkart", -1))
                .hasMessageContaining("amountPaise");
        assertThatThrownBy(() -> service.pay(token, "huge", "freshkart", Long.MAX_VALUE))
                .hasMessageContaining("amountPaise");
    }

    @Test
    void editingTheAuditLogIsNoticed() {
        long seq = db.sql("SELECT max(seq) FROM audit_log").query(Long.class).single();
        String old = db.sql("SELECT details FROM audit_log WHERE seq = ?").param(seq).query(String.class).single();
        db.sql("UPDATE audit_log SET details = 'nothing happened' WHERE seq = ?").param(seq).update();
        assertThat(audit.firstDamagedRow()).isEqualTo(seq);
        db.sql("UPDATE audit_log SET details = ? WHERE seq = ?").params(old, seq).update();
    }

    private List<PaymentService.Payment> atOnce(int n, java.util.function.IntFunction<PaymentService.Payment> job)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Callable<PaymentService.Payment>> jobs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int number = i;
                jobs.add(() -> job.apply(number));
            }
            List<PaymentService.Payment> out = new ArrayList<>();
            for (Future<PaymentService.Payment> f : pool.invokeAll(jobs)) out.add(f.get());
            return out;
        } finally {
            pool.shutdown();
        }
    }
}
