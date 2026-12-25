package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RuleEngineTest {
    private final Instant now = Instant.parse("2027-01-01T10:00:00Z");
    private final RuleEngine rules = new RuleEngine();
    private final Permission p = new Permission(UUID.randomUUID(), "asha", 2000, 5000, 1500,
            now.plusSeconds(60), List.of("freshkart"), "laptop-stand");

    private List<String> check(long spent, boolean revoked, String merchant, long amount, Instant at) {
        return rules.brokenRules(p, spent, revoked, merchant, "laptop-stand", amount, at);
    }

    @Test
    void limitsAreInclusive() {
        assertThat(check(3000, false, "freshkart", 2000, now)).isEmpty();
        assertThat(check(0, false, "freshkart", 2001, now)).hasSize(1);
        assertThat(check(3001, false, "freshkart", 2000, now)).hasSize(1);
    }

    @Test
    void eachRuleCanBlock() {
        assertThat(check(0, true, "freshkart", 100, now)).hasSize(1);
        assertThat(check(0, false, "fresh-kart", 100, now)).hasSize(1);
        assertThat(check(0, false, "freshkart", 0, now)).hasSize(1);
        assertThat(check(0, false, "freshkart", -5, now)).hasSize(1);
        assertThat(check(0, false, "freshkart", 100, now.plusSeconds(60))).hasSize(1);
    }

    @Test
    void wrongItemIsBlockedEvenAtAnAllowedMerchant() {
        assertThat(rules.brokenRules(p, 0, false, "freshkart", "phone-case", 100, now))
                .containsExactly("Item 'phone-case' is not allowed for this permission");
    }

    @Test
    void hugeAmountCannotOverflowTheBudgetCheck() {
        assertThat(check(5000, false, "freshkart", Long.MAX_VALUE, now)).hasSize(2);
    }

    @Test
    void scopeAndCategoryAreEnforced() {
        Permission scoped = new Permission(UUID.randomUUID(), "asha", 2000, 5000, 1500,
                now.plusSeconds(60), List.of("freshkart"), "laptop-stand", List.of("read"), "electronics");
        assertThat(rules.brokenRules(scoped, 0, false, "freshkart", "laptop-stand", "electronics", 100, now))
                .contains("Permission does not include the payments scope");
        Permission paymentsOnly = new Permission(UUID.randomUUID(), "asha", 2000, 5000, 1500,
                now.plusSeconds(60), List.of("freshkart"), "laptop-stand", List.of("payments"), "electronics");
        assertThat(rules.brokenRules(paymentsOnly, 0, false, "freshkart", "laptop-stand", "grocery", 100, now))
                .contains("Category 'grocery' is not allowed for this permission");
        assertThat(rules.brokenRules(p, 0, false, "freshkart", "laptop-stand", "general", "USD", 100, now))
                .contains("Currency 'USD' is not allowed for this permission");
        Permission capped = new Permission(UUID.randomUUID(), "asha", 2000, 5000, 1500,
                now.plusSeconds(60), List.of("freshkart"), "laptop-stand", List.of("payments"), "general", "INR", 1000, 3000);
        assertThat(rules.brokenRules(capped, 900, 900, 0, false, "freshkart", "laptop-stand", "general", "INR", 200, now))
                .contains("Daily spending limit would be exceeded");
    }
}
