package com.digiyac.core.identity.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
import com.digiyac.core.identity.dto.OtpChallengeResponse;
import com.digiyac.core.identity.dto.OtpRequestDto;
import com.digiyac.core.identity.dto.OtpVerifyRequest;
import com.digiyac.core.identity.dto.OtpVerifyResponse;
import com.digiyac.core.identity.entity.OtpChallengeEntity;
import com.digiyac.core.identity.event.OtpChallengeIssuedEvent;
import com.digiyac.core.identity.repository.OtpChallengeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Manages cryptographically-hashed 4-digit OTP challenges (SMS, WhatsApp, Email),
 * PostgreSQL advisory-lock anti-pumping controls, constant-time verification with lockout,
 * and single-use signup verification tokens bound strictly to the verified phone or email destination.
 */
@Service
public class OtpVerificationService {

    private static final Logger log = LoggerFactory.getLogger(OtpVerificationService.class);
    private static final String DEFAULT_DEV_SECRET = "change-this-to-a-long-random-256-bit-secret-in-local-dev";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern GHANA_LOCAL_PHONE = Pattern.compile("^0[0-9]{9}$");
    private static final Pattern GHANA_NO_PLUS_PHONE = Pattern.compile("^233[0-9]{9}$");
    private static final Pattern E164_PHONE = Pattern.compile("^\\+[1-9][0-9]{7,14}$");
    private static final int MAX_VERIFY_ATTEMPTS = 5;
    private static final long BURST_WINDOW_SECONDS = 900L;
    private static final long MAX_REQUESTS_PER_WINDOW = 5L;
    private static final long DAILY_WINDOW_SECONDS = 86_400L;
    private static final long MAX_REQUESTS_PER_DAY = 15L;

    private final OtpChallengeRepository otpChallengeRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final byte[] hmacSecretBytes;
    private final long otpTtlSeconds;
    private final long resendCooldownSeconds;
    private final long verificationTokenTtlSeconds;
    private final boolean requiredOnRegister;
    private final Clock clock;

    @Autowired
    public OtpVerificationService(
            OtpChallengeRepository otpChallengeRepository,
            ApplicationEventPublisher eventPublisher,
            @Value("${digiyac.security.otp.hmac-secret:}") String configuredOtpSecret,
            @Value("${digiyac.security.jwt.secret}") String jwtFallbackSecret,
            @Value("${digiyac.security.otp.ttl-seconds:600}") long otpTtlSeconds,
            @Value("${digiyac.security.otp.cooldown-seconds:60}") long resendCooldownSeconds,
            @Value("${digiyac.security.otp.verification-ttl-seconds:900}") long verificationTokenTtlSeconds,
            @Value("${digiyac.security.otp.required-on-register:false}") boolean requiredOnRegister,
            Environment environment
    ) {
        this(
                otpChallengeRepository,
                eventPublisher,
                resolveAndValidateSecret(configuredOtpSecret, jwtFallbackSecret, requiredOnRegister, environment),
                otpTtlSeconds,
                resendCooldownSeconds,
                verificationTokenTtlSeconds,
                requiredOnRegister,
                Clock.systemUTC()
        );
    }

    private static String resolveAndValidateSecret(
            String configuredOtpSecret,
            String jwtFallbackSecret,
            boolean requiredOnRegister,
            Environment environment
    ) {
        boolean hasDedicatedSecret = configuredOtpSecret != null && !configuredOtpSecret.isBlank();
        String effectiveSecret = hasDedicatedSecret ? configuredOtpSecret.trim() : jwtFallbackSecret;
        if (environment != null) {
            boolean isProd = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile));
            boolean isDevOrTest = !isProd && Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "local".equalsIgnoreCase(profile) || "test".equalsIgnoreCase(profile));
            if (!isDevOrTest && (effectiveSecret == null || effectiveSecret.isBlank()
                    || DEFAULT_DEV_SECRET.equals(effectiveSecret.trim()))) {
                throw new IllegalStateException(
                        "Production startup blocked: OTP_HMAC_SECRET (or JWT_SECRET) must be set to a unique high-entropy secret");
            }
            if (isProd) {
                if (!hasDedicatedSecret) {
                    log.warn("OTP_HMAC_SECRET is not set in prod profile; falling back to JWT_SECRET (configure a dedicated key for separation)");
                }
                if (!requiredOnRegister) {
                    log.warn("OTP_REQUIRED_ON_REGISTER is false in prod profile; unverified signups are permitted");
                }
            }
        }
        return effectiveSecret;
    }

    public OtpVerificationService(
            OtpChallengeRepository otpChallengeRepository,
            ApplicationEventPublisher eventPublisher,
            String hmacSecret,
            long otpTtlSeconds,
            long resendCooldownSeconds,
            long verificationTokenTtlSeconds,
            boolean requiredOnRegister,
            Clock clock
    ) {
        if (hmacSecret == null || hmacSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("OTP HMAC secret must be at least 32 bytes");
        }
        this.otpChallengeRepository = otpChallengeRepository;
        this.eventPublisher = eventPublisher;
        this.hmacSecretBytes = hmacSecret.getBytes(StandardCharsets.UTF_8);
        this.otpTtlSeconds = Math.max(60L, otpTtlSeconds);
        this.resendCooldownSeconds = Math.max(0L, resendCooldownSeconds);
        this.verificationTokenTtlSeconds = Math.max(120L, verificationTokenTtlSeconds);
        this.requiredOnRegister = requiredOnRegister;
        this.clock = clock;
    }

    public boolean isRequiredOnRegister() {
        return requiredOnRegister;
    }

    @Transactional
    public OtpChallengeResponse requestOtp(OtpRequestDto request) {
        if (request == null || request.channel() == null || request.purpose() == null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Channel, purpose, and destination are required");
        }
        String normalizedDestination = normalizeAndValidateDestination(request.channel(), request.destination());
        Instant now = clock.instant();

        // Serialize concurrent OTP requests for the same (purpose, destination) inside this transaction
        // so parallel calls cannot bypass cooldown, 15m burst cap, 24h daily cap, or pending expiry.
        otpChallengeRepository.acquireDestinationLock(request.purpose().name() + ":" + normalizedDestination);

        if (resendCooldownSeconds > 0) {
            Optional<OtpChallengeEntity> latest = otpChallengeRepository
                    .findTopByDestinationAndPurposeOrderByCreatedAtDesc(normalizedDestination, request.purpose());
            if (latest.isPresent()
                    && latest.get().getCreatedAt().plusSeconds(resendCooldownSeconds).isAfter(now)) {
                throw new DomainException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Please wait before requesting another verification code"
                );
            }
        }

        long recentCount = otpChallengeRepository.countByDestinationAndPurposeAndCreatedAtAfter(
                normalizedDestination, request.purpose(), now.minusSeconds(BURST_WINDOW_SECONDS));
        if (recentCount >= MAX_REQUESTS_PER_WINDOW) {
            throw new DomainException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many verification codes requested; please try again shortly"
            );
        }

        long dailyCount = otpChallengeRepository.countByDestinationAndPurposeAndCreatedAtAfter(
                normalizedDestination, request.purpose(), now.minusSeconds(DAILY_WINDOW_SECONDS));
        if (dailyCount >= MAX_REQUESTS_PER_DAY) {
            throw new DomainException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Daily verification code limit reached; please try again tomorrow"
            );
        }

        otpChallengeRepository.expirePendingChallenges(normalizedDestination, request.purpose(), now);

        String rawCode = String.format("%04d", RANDOM.nextInt(10_000));
        Instant expiresAt = now.plusSeconds(otpTtlSeconds);
        String codeHash = computeOtpHmac(request.purpose(), normalizedDestination, expiresAt, rawCode);

        OtpChallengeEntity saved = otpChallengeRepository.save(new OtpChallengeEntity(
                request.channel(),
                request.purpose(),
                normalizedDestination,
                codeHash,
                MAX_VERIFY_ATTEMPTS,
                expiresAt,
                now
        ));

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new OtpChallengeIssuedEvent(
                    saved.getId(),
                    saved.getChannel(),
                    saved.getPurpose(),
                    saved.getDestination(),
                    rawCode,
                    saved.getExpiresAt()
            ));
        }

        return new OtpChallengeResponse(
                saved.getId(),
                saved.getChannel(),
                saved.getPurpose(),
                maskDestination(saved.getChannel(), saved.getDestination()),
                saved.getExpiresAt(),
                now.plusSeconds(resendCooldownSeconds)
        );
    }

    @Transactional(noRollbackFor = DomainException.class)
    public OtpVerifyResponse verifyOtp(OtpVerifyRequest request) {
        if (request == null || request.challengeId() == null || request.code() == null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Challenge ID and 4-digit code are required");
        }
        String rawCode = request.code().trim();
        if (!rawCode.matches("^\\d{4}$")) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Verification code must be 4 digits");
        }

        OtpChallengeEntity challenge = otpChallengeRepository.findByIdForUpdate(request.challengeId())
                .orElseThrow(() -> new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired verification code"));

        Instant now = clock.instant();
        if (challenge.getConsumedAt() != null || challenge.getVerifiedAt() != null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Verification code has already been used");
        }
        if (!challenge.getExpiresAt().isAfter(now)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Verification code has expired; request a new code");
        }
        if (challenge.isLocked()) {
            throw new DomainException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Verification code locked after too many attempts; request a new code"
            );
        }

        String candidateHash = computeOtpHmac(
                challenge.getPurpose(), challenge.getDestination(), challenge.getExpiresAt(), rawCode);
        boolean matched = MessageDigest.isEqual(
                candidateHash.getBytes(StandardCharsets.UTF_8),
                challenge.getCodeHash().getBytes(StandardCharsets.UTF_8)
        );

        if (!matched) {
            challenge.recordFailedAttempt();
            otpChallengeRepository.saveAndFlush(challenge);
            if (challenge.isLocked()) {
                throw new DomainException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Verification code locked after too many attempts; request a new code"
                );
            }
            int remaining = challenge.getMaxAttempts() - challenge.getFailedAttempts();
            throw new DomainException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid verification code (" + remaining + " " + (remaining == 1 ? "attempt" : "attempts") + " remaining)"
            );
        }

        String rawVerificationToken = RefreshTokenRotationTx.generateOpaqueToken();
        Instant verificationExpiresAt = now.plusSeconds(verificationTokenTtlSeconds);
        challenge.markVerified(
                RefreshTokenRotationTx.sha256Hex(rawVerificationToken),
                now,
                verificationExpiresAt
        );
        otpChallengeRepository.saveAndFlush(challenge);

        return new OtpVerifyResponse(
                true,
                challenge.getChannel(),
                maskDestination(challenge.getChannel(), challenge.getDestination()),
                rawVerificationToken,
                verificationExpiresAt
        );
    }

    /**
     * Validates and atomically consumes a single-use signup verification token inside the
     * registration transaction, binding the verified destination to the registering phone or email.
     */
    Optional<OtpChannel> consumeSignupVerificationToken(
            String rawVerificationToken,
            String rawPhone,
            String normalizedEmail
    ) {
        return consumeSignupVerificationToken(rawVerificationToken, rawPhone, normalizedEmail, false);
    }

    /**
     * Validates and atomically consumes a single-use signup verification token inside the
     * registration transaction, binding the verified destination to the registering phone or email.
     * When {@code requirePhoneChannel} is true (e.g., upgrading an existing LIGHT guest account),
     * an EMAIL-only token is rejected BEFORE consumption so guest phone ownership is strictly proven.
     */
    Optional<OtpChannel> consumeSignupVerificationToken(
            String rawVerificationToken,
            String rawPhone,
            String normalizedEmail,
            boolean requirePhoneChannel
    ) {
        if (rawVerificationToken == null || rawVerificationToken.isBlank()) {
            if (requiredOnRegister || requirePhoneChannel) {
                throw new DomainException(
                        HttpStatus.BAD_REQUEST,
                        "Please verify your phone number or email with the 4-digit code before registering"
                );
            }
            return Optional.empty();
        }

        String tokenHash = RefreshTokenRotationTx.sha256Hex(rawVerificationToken.trim());
        OtpChallengeEntity challenge = otpChallengeRepository.findByVerificationTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new DomainException(
                        HttpStatus.BAD_REQUEST, "Invalid or expired verification token"));

        Instant now = clock.instant();
        if (challenge.getPurpose() != OtpPurpose.SIGNUP
                || challenge.getVerifiedAt() == null
                || challenge.getConsumedAt() != null
                || challenge.getVerificationExpiresAt() == null
                || !challenge.getVerificationExpiresAt().isAfter(now)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired verification token");
        }

        if (requirePhoneChannel && challenge.getChannel() == OtpChannel.EMAIL) {
            throw DomainException.conflict(
                    "Phone number is already registered; verify this phone via SMS or WhatsApp to upgrade your guest account"
            );
        }

        boolean destinationMatches;
        if (challenge.getChannel() == OtpChannel.EMAIL) {
            destinationMatches = normalizedEmail != null
                    && challenge.getDestination().equalsIgnoreCase(normalizedEmail.trim());
        } else {
            String normalizedCandidatePhone = normalizePhoneE164(rawPhone);
            destinationMatches = challenge.getDestination().equals(normalizedCandidatePhone);
        }

        if (!destinationMatches) {
            throw new DomainException(
                    HttpStatus.BAD_REQUEST,
                    "Verification token does not match the phone number or email provided"
            );
        }

        challenge.markConsumed(now);
        otpChallengeRepository.save(challenge);
        return Optional.of(challenge.getChannel());
    }

    public static String normalizeAndValidateDestination(OtpChannel channel, String rawDestination) {
        if (rawDestination == null || rawDestination.isBlank()) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Destination is required");
        }
        if (containsControlChars(rawDestination)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Destination contains unsupported characters");
        }
        if (channel == OtpChannel.EMAIL) {
            String email = rawDestination.trim().toLowerCase(Locale.ROOT);
            if (email.length() > 160 || !EMAIL_PATTERN.matcher(email).matches()) {
                throw new DomainException(HttpStatus.BAD_REQUEST, "Please enter a valid email address");
            }
            return email;
        }
        return normalizePhoneE164(rawDestination);
    }

    public static String normalizePhoneE164(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank() || containsControlChars(rawPhone)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Please enter a valid phone number");
        }
        String compact = rawPhone.trim().replaceAll("[\\s()-]+", "");
        if (GHANA_LOCAL_PHONE.matcher(compact).matches()) {
            return "+233" + compact.substring(1);
        }
        if (GHANA_NO_PLUS_PHONE.matcher(compact).matches()) {
            return "+" + compact;
        }
        if (E164_PHONE.matcher(compact).matches()) {
            return compact;
        }
        throw new DomainException(HttpStatus.BAD_REQUEST, "Please enter a valid Ghana or E.164 phone number");
    }

    public static String maskDestination(OtpChannel channel, String destination) {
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

    private String computeOtpHmac(OtpPurpose purpose, String destination, Instant expiresAt, String rawCode) {
        String message = purpose.name() + ":" + destination + ":" + expiresAt.toEpochMilli() + ":" + rawCode;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacSecretBytes, "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private static boolean containsControlChars(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
