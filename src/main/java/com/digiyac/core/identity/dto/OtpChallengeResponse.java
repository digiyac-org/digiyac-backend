package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;

import java.time.Instant;
import java.util.UUID;

/**
 * Response returned when an OTP challenge is created. Never contains the raw OTP code.
 */
public record OtpChallengeResponse(
        UUID challengeId,
        OtpChannel channel,
        OtpPurpose purpose,
        String maskedDestination,
        Instant expiresAt,
        Instant resendAvailableAt
) {
}
