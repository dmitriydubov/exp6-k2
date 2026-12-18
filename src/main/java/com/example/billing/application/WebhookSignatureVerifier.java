package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks the {@code Gateway-Signature} header {@code t=<unix seconds>,v1=<hex>} of a webhook: the format, the
 * distance between {@code t} and the service clock, then HMAC-SHA256 over {@code <t>.<raw body>} compared in constant
 * time. Neither the secret nor the header reaches an exception text.
 */
public class WebhookSignatureVerifier {

    private static final Pattern HEADER = Pattern.compile("t=(\\d{1,18}),v1=([^,\\s]{1,128})");
    private static final String ALGORITHM = "HmacSHA256";
    private static final byte SEPARATOR = '.';

    private final byte[] secret;
    private final Duration tolerance;
    private final Clock clock;

    public WebhookSignatureVerifier(String secret, Duration tolerance, Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.tolerance = tolerance;
        this.clock = clock;
    }

    public void verify(String header, byte[] body) {
        Matcher parts = Optional.ofNullable(header)
                .map(HEADER::matcher)
                .filter(Matcher::matches)
                .orElseThrow(() -> BillingException.unauthorized("INVALID_SIGNATURE", "Gateway-Signature"));
        String timestamp = parts.group(1);
        requireFresh(Long.parseLong(timestamp));
        byte[] expected = sign(timestamp, body).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, parts.group(2).getBytes(StandardCharsets.UTF_8))) {
            throw BillingException.unauthorized("INVALID_SIGNATURE", "v1");
        }
    }

    private void requireFresh(long signedAtSeconds) {
        Duration sinceEpoch = Duration.between(Instant.EPOCH, clock.instant());
        Duration skew = Duration.ofSeconds(signedAtSeconds).minus(sinceEpoch).abs();
        if (skew.compareTo(tolerance) > 0) {
            throw BillingException.unauthorized("STALE_SIGNATURE", "t");
        }
    }

    private String sign(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update(SEPARATOR);
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", ex);
        }
    }
}
