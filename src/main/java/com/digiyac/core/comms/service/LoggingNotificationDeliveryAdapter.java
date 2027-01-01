package com.digiyac.core.comms.service;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Arrays;

/**
 * Safe local-dev / fallback notification logger. Never logs raw OTP codes or password-reset tokens
 * in production; logs raw verification secrets only when an explicit {@code local} or {@code test}
 * profile is active without {@code prod}/{@code production}.
 */
@Component
public class LoggingNotificationDeliveryAdapter {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationDeliveryAdapter.class);

    private final boolean logRawSecretsAllowed;

    public LoggingNotificationDeliveryAdapter(Environment environment) {
        if (environment == null) {
            this.logRawSecretsAllowed = false;
        } else {
            boolean isProd = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
            boolean isDevOrTest = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(p -> "local".equalsIgnoreCase(p) || "test".equalsIgnoreCase(p));
            this.logRawSecretsAllowed = !isProd && isDevOrTest;
        }
    }

    public boolean isLogRawSecretsAllowed() {
        return logRawSecretsAllowed;
    }

    public void logOtp(OtpChannel channel, OtpPurpose purpose, String destination, String rawCode, Instant expiresAt) {
        String masked = maskDestination(channel, destination);
        if (logRawSecretsAllowed) {
            log.info("[LOCAL-DEV OTP] channel={} purpose={} target={} code={} expiresAt={}",
                    channel, purpose, masked, rawCode, expiresAt);
        } else {
            log.warn("OTP requested channel={} purpose={} target={} expiresAt={}, but external provider is not configured",
                    channel, purpose, masked, expiresAt);
        }
    }

    public void logPasswordReset(String email, String phone, String rawToken, Instant expiresAt) {
        String masked = email != null && !email.isBlank()
                ? maskDestination(OtpChannel.EMAIL, email)
                : maskDestination(OtpChannel.SMS, phone);
        if (logRawSecretsAllowed) {
            log.info("[LOCAL-DEV PASSWORD RESET] target={} token={} expiresAt={}", masked, rawToken, expiresAt);
        } else {
            log.warn("Password reset requested target={} expiresAt={}, but external provider is not configured",
                    masked, expiresAt);
        }
    }

    public void logTransactionalAlert(OtpChannel channel, String destination, String subject, String body) {
        String masked = maskDestination(channel, destination);
        log.info("[TRANSACTIONAL ALERT FALLBACK] channel={} target={} subject={}", channel, masked, subject);
        if (logRawSecretsAllowed) {
            log.debug("[LOCAL-DEV ALERT BODY] target={} body={}", masked, body);
        }
    }

    private static String maskDestination(OtpChannel channel, String destination) {
        if (destination == null || destination.isBlank()) {
            return "***";
        }
        if (channel == OtpChannel.EMAIL && destination.contains("@")) {
            int at = destination.indexOf('@');
            String prefix = at <= 2 ? "*" : destination.substring(0, 2) + "***";
            return prefix + destination.substring(at);
        }
        if (destination.length() >= 7) {
            return destination.substring(0, 4) + "****" + destination.substring(destination.length() - 3);
        }
        return "***";
    }
}
