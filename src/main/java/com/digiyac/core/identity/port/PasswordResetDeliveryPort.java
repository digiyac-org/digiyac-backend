package com.digiyac.core.identity.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Outbound port for delivering self-service password reset tokens via email, WhatsApp, or SMS.
 * Implemented locally by {@code LoggingPasswordResetDeliveryAdapter}; replace or annotate
 * {@code @Primary} when BE-10 messaging providers are wired.
 */
public interface PasswordResetDeliveryPort {

    void sendPasswordResetToken(UUID userId, String email, String phone, String rawToken, Instant expiresAt);
}
