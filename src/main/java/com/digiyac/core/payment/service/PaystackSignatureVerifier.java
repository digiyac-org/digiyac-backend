package com.digiyac.core.payment.service;

import com.digiyac.core.payment.config.PaystackProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Verifies Paystack webhook signatures using HMAC-SHA512 and constant-time comparison.
 */
@Component
public class PaystackSignatureVerifier {

    private static final String HMAC_SHA512 = "HmacSHA512";
    private final PaystackProperties properties;

    public PaystackSignatureVerifier(PaystackProperties properties) {
        this.properties = properties;
    }

    public boolean verify(byte[] rawBody, String signatureHeader) {
        String secret = properties.effectiveWebhookSecret();
        if (secret.isBlank() || signatureHeader == null || signatureHeader.isBlank() || rawBody == null) {
            return false;
        }
        String computed = computeHmacSha512Hex(rawBody, secret);
        return MessageDigest.isEqual(
                computed.getBytes(StandardCharsets.UTF_8),
                signatureHeader.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
    }

    public static String computeHmacSha512Hex(byte[] payload, String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA512);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA512));
            return HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA512 signature", ex);
        }
    }
}
