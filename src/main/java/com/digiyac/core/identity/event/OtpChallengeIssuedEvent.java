package com.digiyac.core.identity.event;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
import com.digiyac.core.identity.service.OtpVerificationService;

import java.time.Instant;
import java.util.UUID;

/**
 * Published inside the OTP creation transaction and dispatched strictly {@code AFTER_COMMIT}
 * so rolled-back transactions never send invalid verification codes.
 */
public record OtpChallengeIssuedEvent(
        UUID challengeId,
        OtpChannel channel,
        OtpPurpose purpose,
        String destination,
        String rawCode,
        Instant expiresAt
) {
    @Override
    public String toString() {
        return "OtpChallengeIssuedEvent[challengeId=" + challengeId
                + ", channel=" + channel
                + ", purpose=" + purpose
                + ", destination=" + OtpVerificationService.maskDestination(channel, destination)
                + ", rawCode=****, expiresAt=" + expiresAt + "]";
    }
}
