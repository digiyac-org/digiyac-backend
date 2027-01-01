package com.digiyac.core.identity.port;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;

import java.time.Instant;

/**
 * Outbound delivery port for authentication OTP codes (implemented by {@code comms}).
 */
public interface OtpDeliveryPort {

    void sendOtp(OtpChannel channel, OtpPurpose purpose, String destination, String rawCode, Instant expiresAt);
}
