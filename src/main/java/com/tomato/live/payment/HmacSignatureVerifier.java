package com.tomato.live.payment;

import com.tomato.live.common.ApiException;
import com.tomato.live.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Verifies X-Signature header of format: t=<unix_seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>.
 * Enforces constant-time comparison and timestamp replay tolerance.
 */
@Component
public class HmacSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private final AppProperties properties;

    public HmacSignatureVerifier(AppProperties properties) {
        this.properties = properties;
    }

    public void verify(String signatureHeader, byte[] rawBody) {
        String secret = properties.getPayment().getWebhookSecret();
        if (secret == null || secret.isBlank()) {
            throw ApiException.serviceUnavailable("WEBHOOK_SECRET_NOT_CONFIGURED",
                    "PAYMENT_WEBHOOK_SECRET is not configured on this server");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Missing X-Signature header");
        }

        String timestampPart = null;
        String signaturePart = null;
        for (String segment : signatureHeader.split(",")) {
            String trimmed = segment.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0) continue;
            String key = trimmed.substring(0, eq).trim();
            String val = trimmed.substring(eq + 1).trim();
            if ("t".equals(key)) {
                timestampPart = val;
            } else if ("v1".equals(key)) {
                signaturePart = val.toLowerCase();
            }
        }

        if (timestampPart == null || signaturePart == null || signaturePart.isBlank()) {
            throw ApiException.unauthorized("INVALID_SIGNATURE",
                    "Malformed X-Signature header; expected t=<unix>,v1=<hex>");
        }

        long timestampSeconds;
        try {
            timestampSeconds = Long.parseLong(timestampPart);
        } catch (NumberFormatException ex) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Invalid timestamp in X-Signature header");
        }

        long nowSeconds = Instant.now().getEpochSecond();
        long tolerance = properties.getPayment().getWebhookToleranceSeconds();
        if (Math.abs(nowSeconds - timestampSeconds) > tolerance) {
            throw ApiException.unauthorized("SIGNATURE_EXPIRED",
                    "Webhook signature timestamp is outside the allowed tolerance window (" + tolerance + "s)");
        }

        String expectedHex = computeSignature(secret, timestampPart, rawBody);
        boolean matches = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                signaturePart.getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Webhook signature verification failed");
        }
    }

    public static String computeSignature(String secret, String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(rawBody);
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }
}
