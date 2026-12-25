package com.agentpay;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** The heart of the project: plain if-conditions. No AI is involved in this decision. */
@Component
public class RuleEngine {

    /** Returns every broken rule. An empty list means the payment is allowed. */
    public List<String> brokenRules(Permission p, long alreadySpent, boolean revoked,
                                    String merchant, String item, long amount, Instant now) {
        return brokenRules(p, alreadySpent, revoked, merchant, item, "general", amount, now);
    }

    public List<String> brokenRules(Permission p, long alreadySpent, boolean revoked,
                                    String merchant, String item, String category, long amount, Instant now) {
        return brokenRules(p, alreadySpent, revoked, merchant, item, category, "INR", amount, now);
    }

    public List<String> brokenRules(Permission p, long alreadySpent, boolean revoked,
                                    String merchant, String item, String category, String currency,
                                    long amount, Instant now) {
        return brokenRules(p, alreadySpent, 0, 0, revoked, merchant, item, category, currency, amount, now);
    }

    public List<String> brokenRules(Permission p, long alreadySpent, long dailySpent, long monthlySpent,
                                    boolean revoked, String merchant, String item, String category, String currency,
                                    long amount, Instant now) {
        List<String> broken = new ArrayList<>();
        if (amount <= 0) broken.add("Amount must be more than zero");
        if (!p.scopes().contains("payments")) broken.add("Permission does not include the payments scope");
        if (revoked) broken.add("Permission was cancelled by the user");
        if (!now.isBefore(p.expiresAt())) broken.add("Permission has expired");
        if (!p.merchants().contains(merchant)) broken.add("Merchant '" + merchant + "' is not on the allowed list");
        if (!p.item().equals(item)) broken.add("Item '" + item + "' is not allowed for this permission");
        if (!p.category().equals(category)) broken.add("Category '" + category + "' is not allowed for this permission");
        if (!p.currency().equals(currency)) broken.add("Currency '" + currency + "' is not allowed for this permission");
        if (amount > p.maxPerPayment()) broken.add("Amount is over the per-payment limit");
        // Written as a subtraction because "alreadySpent + amount" could overflow a long.
        if (amount > p.maxTotal() - alreadySpent) broken.add("Total budget would be exceeded");
        if (p.dailyLimit() < p.maxTotal() && amount > p.dailyLimit() - dailySpent)
            broken.add("Daily spending limit would be exceeded");
        if (p.monthlyLimit() < p.maxTotal() && amount > p.monthlyLimit() - monthlySpent)
            broken.add("Monthly spending limit would be exceeded");
        return broken;
    }

    public boolean needsUser(Permission p, long amount) {
        return amount > p.askAbove();
    }
}
