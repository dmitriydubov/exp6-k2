package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs webhook bodies the way the gateway does: HMAC-SHA256 over {@code <t>.<body>}, lowercase hex.
 */
public final class WebhookSigner {

    public static final long T0_SECONDS = 1_804_680_000L;

    private WebhookSigner() {
    }

    public static String header(String secret, long t, byte[] body) {
        return "t=" + t + ",v1=" + hex(secret, t, body);
    }

    public static String header(long t, String body) {
        return header(PaymentTestFixture.SECRET, t, body.getBytes(StandardCharsets.UTF_8));
    }

    public static String hex(String secret, long t, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
