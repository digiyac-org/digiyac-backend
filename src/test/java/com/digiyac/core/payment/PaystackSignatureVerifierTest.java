package com.digiyac.core.payment;

import com.digiyac.core.payment.config.PaystackProperties;
import com.digiyac.core.payment.service.PaystackSignatureVerifier;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaystackSignatureVerifierTest {

    private static final String SECRET = "sk_test_unit_secret_key";

    private PaystackSignatureVerifier verifier(String secret, String webhookSecret) {
        return new PaystackSignatureVerifier(new PaystackProperties(
                secret, webhookSecret, "https://api.paystack.co", "GHS", "http://localhost:3000/payment/callback", 5000, 15000, 2000, 500000
        ));
    }

    @Test
    void acceptsValidHmacSha512Signature() {
        byte[] payload = "{\"event\":\"charge.success\",\"data\":{\"reference\":\"DGY-TOP-123\"}}".getBytes(StandardCharsets.UTF_8);
        String sig = PaystackSignatureVerifier.computeHmacSha512Hex(payload, SECRET);

        assertTrue(verifier(SECRET, "").verify(payload, sig));
    }

    @Test
    void rejectsInvalidOrMissingSignature() {
        byte[] payload = "{\"event\":\"charge.success\"}".getBytes(StandardCharsets.UTF_8);

        assertFalse(verifier(SECRET, "").verify(payload, "deadbeef"));
        assertFalse(verifier(SECRET, "").verify(payload, null));
        assertFalse(verifier(SECRET, "").verify(payload, ""));
    }

    @Test
    void prefersExplicitWebhookSecretWhenConfigured() {
        byte[] payload = "{\"event\":\"transfer.success\"}".getBytes(StandardCharsets.UTF_8);
        String webhookSecret = "whsec_explicit_test";
        String validSig = PaystackSignatureVerifier.computeHmacSha512Hex(payload, webhookSecret);
        String wrongSig = PaystackSignatureVerifier.computeHmacSha512Hex(payload, SECRET);

        PaystackSignatureVerifier v = verifier(SECRET, webhookSecret);
        assertTrue(v.verify(payload, validSig));
        assertFalse(v.verify(payload, wrongSig));
    }
}
