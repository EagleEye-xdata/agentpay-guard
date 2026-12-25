package com.agentpay;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the user allows the agent to do. */
public record Permission(
        UUID id,
        String accountId,
        long maxPerPayment,
        long maxTotal,
        long askAbove,          // above this amount, the user must confirm
        Instant expiresAt,
        List<String> merchants,
        String item,
        List<String> scopes,
        String category,
        String currency,
        long dailyLimit,
        long monthlyLimit) {

    public Permission(UUID id, String accountId, long maxPerPayment, long maxTotal, long askAbove,
                      Instant expiresAt, List<String> merchants, String item) {
        this(id, accountId, maxPerPayment, maxTotal, askAbove, expiresAt, merchants, item,
                List.of("payments"), "general", "INR", maxTotal, maxTotal);
    }

    public Permission(UUID id, String accountId, long maxPerPayment, long maxTotal, long askAbove,
                      Instant expiresAt, List<String> merchants, String item,
                      List<String> scopes, String category) {
        this(id, accountId, maxPerPayment, maxTotal, askAbove, expiresAt, merchants, item,
                scopes, category, "INR", maxTotal, maxTotal);
    }
}
