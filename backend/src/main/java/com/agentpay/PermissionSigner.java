package com.agentpay;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Turns a permission into a token: "data.signature".
 * Anyone can read the data, but only this server knows the secret needed to
 * make a matching signature. If the agent edits the data, the check fails.
 */
@Component
public class PermissionSigner {
    private final SecretKeySpec secret;

    public PermissionSigner(@Value("${agentpay.signing-secret}") String secret) {
        this.secret = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public String createToken(Permission p) {
        String data = String.join("|",
                p.id().toString(), p.accountId(),
                Long.toString(p.maxPerPayment()), Long.toString(p.maxTotal()), Long.toString(p.askAbove()),
                Long.toString(p.expiresAt().getEpochSecond()),
                String.join(",", p.merchants()), p.item(),
                String.join(",", p.scopes()), p.category(), p.currency(),
                Long.toString(p.dailyLimit()), Long.toString(p.monthlyLimit()));
        byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
        return encode(bytes) + "." + encode(sign(bytes));
    }

    /** Returns empty if the token was edited, invented or damaged. */
    public Optional<Permission> readToken(String token) {
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 2) return Optional.empty();
            byte[] data = Base64.getUrlDecoder().decode(parts[0]);
            byte[] signature = Base64.getUrlDecoder().decode(parts[1]);
            // Check the signature BEFORE trusting anything inside the data.
            if (!MessageDigest.isEqual(signature, sign(data))) return Optional.empty();

            String[] f = new String(data, StandardCharsets.UTF_8).split("\\|", -1);
            return Optional.of(new Permission(UUID.fromString(f[0]), f[1],
                    Long.parseLong(f[2]), Long.parseLong(f[3]), Long.parseLong(f[4]),
                    Instant.ofEpochSecond(Long.parseLong(f[5])), List.of(f[6].split(",")), f[7],
                    List.of(f[8].split(",")), f[9], f[10], Long.parseLong(f[11]), Long.parseLong(f[12])));
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) { // not valid Base64 or fields
            return Optional.empty();
        }
    }

    private byte[] sign(byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
