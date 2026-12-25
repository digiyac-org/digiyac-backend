package com.digiyac.core.payment.client;

import com.digiyac.core.common.DomainException;
import org.springframework.http.HttpStatus;

/**
 * Thrown when a Paystack request outcome is ambiguous (network timeout, connection reset, or 5xx).
 * Callers MUST NOT assume failure or reverse financial holds on this exception; verify via API or webhook.
 */
public class PaystackAmbiguousException extends DomainException {

    public PaystackAmbiguousException(String message) {
        super(HttpStatus.BAD_GATEWAY, message);
    }
}
