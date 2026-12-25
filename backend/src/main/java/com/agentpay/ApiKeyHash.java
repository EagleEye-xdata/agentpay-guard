package com.agentpay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Hashes high-entropy API keys before comparison or configuration use. */
final class ApiKeyHash {
    private ApiKeyHash() {
    }

    static String sha256(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
