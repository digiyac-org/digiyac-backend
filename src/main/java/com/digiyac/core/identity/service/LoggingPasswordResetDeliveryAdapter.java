package com.digiyac.core.identity.service;

import com.digiyac.core.identity.port.PasswordResetDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

/**
 * Default password-reset delivery adapter. Never prints raw reset tokens in production;
 * logs the reset token only when running with an explicit {@code local} or {@code test} profile.
 */
@Component
public class LoggingPasswordResetDeliveryAdapter implements PasswordResetDeliveryPort {

    private static final Logger log = LoggerFactory.getLogger(LoggingPasswordResetDeliveryAdapter.class);

    private final boolean logRawTokenAllowed;

    public LoggingPasswordResetDeliveryAdapter(Environment environment) {
        if (environment == null) {
            this.logRawTokenAllowed = false;
        } else {
            boolean isProd = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile));
            boolean isDevOrTest = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "local".equalsIgnoreCase(profile) || "test".equalsIgnoreCase(profile));
            this.logRawTokenAllowed = !isProd && isDevOrTest;
        }
    }

    @Override
    public void sendPasswordResetToken(UUID userId, String email, String phone, String rawToken, Instant expiresAt) {
        if (logRawTokenAllowed) {
            log.info("[LOCAL-DEV PASSWORD RESET] userId={} target={} token={} expiresAt={}",
                    userId, maskTarget(email, phone), rawToken, expiresAt);
        } else {
            log.warn("Password reset requested for userId={} target={} expiresAt={}, but no external delivery provider (BE-10) is configured",
                    userId, maskTarget(email, phone), expiresAt);
        }
    }

    private static String maskTarget(String email, String phone) {
        if (email != null && email.contains("@")) {
            int at = email.indexOf('@');
            String prefix = at <= 2 ? "*" : email.substring(0, 2) + "***";
            return prefix + email.substring(at);
        }
        if (phone != null && phone.length() >= 4) {
            return "***" + phone.substring(phone.length() - 4);
        }
        return "***";
    }
}
