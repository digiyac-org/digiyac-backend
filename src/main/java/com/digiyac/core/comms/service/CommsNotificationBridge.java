package com.digiyac.core.comms.service;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
import com.digiyac.core.identity.port.OtpDeliveryPort;
import com.digiyac.core.identity.port.PasswordResetDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/**
 * Primary notification router implementing {@link OtpDeliveryPort} and {@link PasswordResetDeliveryPort}.
 * Routes live traffic to Arkesel SMS / Resend Email when configured, and degrades cleanly to
 * {@link LoggingNotificationDeliveryAdapter} in local development without external credentials.
 */
@Primary
@Component
public class CommsNotificationBridge implements OtpDeliveryPort, PasswordResetDeliveryPort {

    private static final Logger log = LoggerFactory.getLogger(CommsNotificationBridge.class);

    private final ArkeselSmsNotificationAdapter arkeselSmsAdapter;
    private final ResendEmailNotificationAdapter resendEmailAdapter;
    private final LoggingNotificationDeliveryAdapter loggingAdapter;
    private final String appBaseUrl;
    private final Clock clock;

    @Autowired
    public CommsNotificationBridge(
            ArkeselSmsNotificationAdapter arkeselSmsAdapter,
            ResendEmailNotificationAdapter resendEmailAdapter,
            LoggingNotificationDeliveryAdapter loggingAdapter,
            @Value("${digiyac.notifications.app-base-url:http://localhost:3000}") String appBaseUrl,
            Environment environment
    ) {
        this(arkeselSmsAdapter, resendEmailAdapter, loggingAdapter, appBaseUrl, Clock.systemUTC(), environment);
    }

    public CommsNotificationBridge(
            ArkeselSmsNotificationAdapter arkeselSmsAdapter,
            ResendEmailNotificationAdapter resendEmailAdapter,
            LoggingNotificationDeliveryAdapter loggingAdapter,
            String appBaseUrl
    ) {
        this(arkeselSmsAdapter, resendEmailAdapter, loggingAdapter, appBaseUrl, Clock.systemUTC(), null);
    }

    public CommsNotificationBridge(
            ArkeselSmsNotificationAdapter arkeselSmsAdapter,
            ResendEmailNotificationAdapter resendEmailAdapter,
            LoggingNotificationDeliveryAdapter loggingAdapter,
            String appBaseUrl,
            Clock clock,
            Environment environment
    ) {
        this.arkeselSmsAdapter = arkeselSmsAdapter;
        this.resendEmailAdapter = resendEmailAdapter;
        this.loggingAdapter = loggingAdapter;
        String cleanBase = appBaseUrl == null || appBaseUrl.isBlank()
                ? "http://localhost:3000"
                : appBaseUrl.trim().replaceAll("/+$", "");
        this.appBaseUrl = cleanBase;
        this.clock = clock == null ? Clock.systemUTC() : clock;

        if (environment != null) {
            boolean isProd = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile));
            String lower = cleanBase.toLowerCase(Locale.ROOT);
            if (isProd && (lower.startsWith("http://localhost") || lower.startsWith("http://127.0.0.1"))) {
                log.warn("DIGIYAC_APP_BASE_URL points to localhost in prod profile ({}); update to production HTTPS origin", cleanBase);
            }
        }
    }

    @Override
    public void sendOtp(OtpChannel channel, OtpPurpose purpose, String destination, String rawCode, Instant expiresAt) {
        long minutes = remainingMinutes(expiresAt, 10L);
        String message = "Your DIGIYAC verification code is " + rawCode
                + ". It expires in " + minutes + (minutes == 1 ? " minute" : " minutes")
                + ". Never share this code with anyone.";
        boolean delivered = false;

        if (channel == OtpChannel.EMAIL) {
            if (resendEmailAdapter != null && resendEmailAdapter.isConfigured()) {
                delivered = resendEmailAdapter.sendEmail(
                        destination,
                        "Your DIGIYAC verification code",
                        message
                );
            }
        } else {
            // SMS and WhatsApp route through Arkesel SMS until a dedicated WhatsApp BSP key is provisioned.
            if (arkeselSmsAdapter != null && arkeselSmsAdapter.isConfigured()) {
                delivered = arkeselSmsAdapter.sendSms(destination, message);
            }
        }

        if (!delivered && loggingAdapter != null) {
            loggingAdapter.logOtp(channel, purpose, destination, rawCode, expiresAt);
        }
    }

    @Override
    public void sendPasswordResetToken(UUID userId, String email, String phone, String rawToken, Instant expiresAt) {
        long minutes = remainingMinutes(expiresAt, 15L);
        String resetUrl = appBaseUrl + "/reset-password?token="
                + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
        boolean delivered = false;

        if (email != null && !email.isBlank() && resendEmailAdapter != null && resendEmailAdapter.isConfigured()) {
            String body = "Reset your DIGIYAC password using this link (expires in "
                    + minutes + (minutes == 1 ? " minute" : " minutes") + "):\n\n"
                    + resetUrl + "\n\nIf you did not request a password reset, you can safely ignore this email.";
            delivered = resendEmailAdapter.sendEmail(email, "Reset your DIGIYAC password", body);
        }
        if (!delivered && phone != null && !phone.isBlank() && arkeselSmsAdapter != null && arkeselSmsAdapter.isConfigured()) {
            String body = "DIGIYAC password reset link (valid " + minutes + " min): " + resetUrl;
            delivered = arkeselSmsAdapter.sendSms(phone, body);
        }

        if (!delivered && loggingAdapter != null) {
            loggingAdapter.logPasswordReset(email, phone, rawToken, expiresAt);
        }
    }

    private long remainingMinutes(Instant expiresAt, long fallbackMinutes) {
        if (expiresAt == null) {
            return fallbackMinutes;
        }
        long seconds = Duration.between(clock.instant(), expiresAt).getSeconds();
        if (seconds <= 0) {
            return 1L;
        }
        return Math.max(1L, (seconds + 59L) / 60L);
    }

    public void sendTransactionalAlert(String email, String phone, String subject, String body) {
        boolean delivered = false;
        if (phone != null && !phone.isBlank() && arkeselSmsAdapter != null && arkeselSmsAdapter.isConfigured()) {
            delivered = arkeselSmsAdapter.sendSms(phone, body);
        }
        if (email != null && !email.isBlank() && resendEmailAdapter != null && resendEmailAdapter.isConfigured()) {
            delivered = resendEmailAdapter.sendEmail(email, subject, body) || delivered;
        }
        if (!delivered && loggingAdapter != null) {
            OtpChannel fallbackChannel = phone != null && !phone.isBlank() ? OtpChannel.SMS : OtpChannel.EMAIL;
            String target = phone != null && !phone.isBlank() ? phone : email;
            loggingAdapter.logTransactionalAlert(fallbackChannel, target, subject, body);
        }
    }

    public String getAppBaseUrl() {
        return appBaseUrl;
    }
}
