package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.OtpChannel;

import java.time.Instant;

public record OtpVerifyResponse(
        boolean verified,
        OtpChannel channel,
        String maskedDestination,
        String verificationToken,
        Instant verificationExpiresAt
) {
    @Override
    public String toString() {
        return "OtpVerifyResponse[verified=" + verified
                + ", channel=" + channel
                + ", maskedDestination=" + maskedDestination
                + ", verificationToken=[REDACTED], verificationExpiresAt=" + verificationExpiresAt + "]";
    }
}
