package com.digiyac.core.identity.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Published inside the password-reset request transaction so outbound token delivery runs
 * strictly after the token hash is durably committed to PostgreSQL.
 */
public record PasswordResetRequestedEvent(
        UUID userId,
        String email,
        String phone,
        String rawToken,
        Instant expiresAt
) {
    @Override
    public String toString() {
        return "PasswordResetRequestedEvent[userId=" + userId
                + ", rawToken=[REDACTED], expiresAt=" + expiresAt + "]";
    }
}
