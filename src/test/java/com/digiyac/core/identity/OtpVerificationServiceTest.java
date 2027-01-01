package com.digiyac.core.identity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.GuestCheckoutRequest;
import com.digiyac.core.identity.dto.OtpChallengeResponse;
import com.digiyac.core.identity.dto.OtpRequestDto;
import com.digiyac.core.identity.dto.OtpVerifyRequest;
import com.digiyac.core.identity.dto.OtpVerifyResponse;
import com.digiyac.core.identity.dto.RegisterUserRequest;
import com.digiyac.core.identity.entity.AuthRefreshTokenEntity;
import com.digiyac.core.identity.entity.OtpChallengeEntity;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.event.OtpChallengeIssuedEvent;
import com.digiyac.core.identity.repository.AuthRefreshTokenRepository;
import com.digiyac.core.identity.repository.OtpChallengeRepository;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.service.IdentityService;
import com.digiyac.core.identity.service.OtpVerificationService;
import com.digiyac.core.identity.service.RefreshTokenRotationTx;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OtpVerificationServiceTest {

    private Map<UUID, OtpChallengeEntity> challenges;
    private Map<UUID, UserEntity> users;
    private Map<UUID, AuthRefreshTokenEntity> refreshTokens;
    private List<Object> publishedEvents;
    private List<String> acquiredLockKeys;
    private AtomicReference<Instant> currentInstant;
    private OtpChallengeRepository otpChallengeRepository;
    private UserRepository userRepository;
    private RefreshTokenRotationTx refreshTokenRotationTx;
    private OtpVerificationService strictOtpService;
    private IdentityService strictIdentityService;

    @BeforeEach
    void setUp() {
        challenges = new HashMap<>();
        users = new HashMap<>();
        refreshTokens = new HashMap<>();
        publishedEvents = new ArrayList<>();
        acquiredLockKeys = new ArrayList<>();
        currentInstant = new AtomicReference<>(Instant.parse("2027-01-01T02:00:00Z"));

        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return currentInstant.get(); }
        };

        otpChallengeRepository = (OtpChallengeRepository) Proxy.newProxyInstance(
                OtpChallengeRepository.class.getClassLoader(),
                new Class<?>[]{OtpChallengeRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "acquireDestinationLock" -> {
                        acquiredLockKeys.add((String) args[0]);
                        yield 1;
                    }
                    case "save", "saveAndFlush" -> {
                        OtpChallengeEntity c = (OtpChallengeEntity) args[0];
                        if (c.getId() == null) c.setIdForTest(UUID.randomUUID());
                        challenges.put(c.getId(), c);
                        yield c;
                    }
                    case "findByIdForUpdate" -> Optional.ofNullable(challenges.get((UUID) args[0]));
                    case "findByVerificationTokenHashForUpdate" -> challenges.values().stream()
                            .filter(c -> args[0].equals(c.getVerificationTokenHash()))
                            .findFirst();
                    case "findTopByDestinationAndPurposeOrderByCreatedAtDesc" -> challenges.values().stream()
                            .filter(c -> c.getDestination().equals(args[0]) && c.getPurpose() == args[1])
                            .max(Comparator.comparing(OtpChallengeEntity::getCreatedAt));
                    case "countByDestinationAndPurposeAndCreatedAtAfter" -> challenges.values().stream()
                            .filter(c -> c.getDestination().equals(args[0])
                                    && c.getPurpose() == args[1]
                                    && c.getCreatedAt().isAfter((Instant) args[2]))
                            .count();
                    case "expirePendingChallenges" -> {
                        int count = 0;
                        for (OtpChallengeEntity c : challenges.values()) {
                            if (c.getDestination().equals(args[0])
                                    && c.getPurpose() == args[1]
                                    && c.getVerifiedAt() == null
                                    && c.getConsumedAt() == null) {
                                c.markConsumed((Instant) args[2]);
                                count++;
                            }
                        }
                        yield count;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        userRepository = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        UserEntity u = (UserEntity) args[0];
                        if (u.getId() == null) u.setIdForTest(UUID.randomUUID());
                        users.put(u.getId(), u);
                        yield u;
                    }
                    case "findById", "findByIdForUpdate" -> Optional.ofNullable(users.get((UUID) args[0]));
                    case "findByPhone" -> users.values().stream()
                            .filter(u -> u.getPhone().equals(args[0]))
                            .findFirst();
                    case "existsByEmailIgnoreCase" -> users.values().stream()
                            .anyMatch(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        strictOtpService = new OtpVerificationService(
                otpChallengeRepository,
                publishedEvents::add,
                "super-secret-otp-hmac-signing-key-32-bytes-minimum",
                600L,
                60L,
                900L,
                true,
                mutableClock
        );

        JwtTokenService jwtTokenService = new JwtTokenService(
                "super-secret-test-signing-key-32-bytes-minimum",
                900L,
                new ObjectMapper(),
                mutableClock
        );

        AuthRefreshTokenRepository refreshRepo = (AuthRefreshTokenRepository) Proxy.newProxyInstance(
                AuthRefreshTokenRepository.class.getClassLoader(),
                new Class<?>[]{AuthRefreshTokenRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        AuthRefreshTokenEntity t = (AuthRefreshTokenEntity) args[0];
                        if (t.getId() == null) t.setIdForTest(UUID.randomUUID());
                        refreshTokens.put(t.getId(), t);
                        yield t;
                    }
                    case "findUserIdByTokenHash" -> refreshTokens.values().stream()
                            .filter(t -> t.getTokenHash().equals(args[0]))
                            .map(AuthRefreshTokenEntity::getUserId)
                            .findFirst();
                    case "findByTokenHashForUpdate" -> refreshTokens.values().stream()
                            .filter(t -> t.getTokenHash().equals(args[0]))
                            .findFirst();
                    case "revokeAllActiveByUserId" -> {
                        int count = 0;
                        for (AuthRefreshTokenEntity t : refreshTokens.values()) {
                            if (t.getUserId().equals(args[0]) && t.getRevokedAt() == null) {
                                t.revoke((Instant) args[1], null);
                                count++;
                            }
                        }
                        yield count;
                    }
                    case "revokeActiveByFamilyId" -> {
                        int count = 0;
                        for (AuthRefreshTokenEntity t : refreshTokens.values()) {
                            if (t.getFamilyId().equals(args[0]) && t.getRevokedAt() == null) {
                                t.revoke((Instant) args[1], null);
                                count++;
                            }
                        }
                        yield count;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );
        refreshTokenRotationTx = new RefreshTokenRotationTx(
                refreshRepo, userRepository, jwtTokenService, 2_592_000L, mutableClock);

        strictIdentityService = new IdentityService(
                userRepository,
                mock(RunnerProfileRepository.class),
                new BCryptPasswordEncoder(),
                jwtTokenService,
                publishedEvents::add,
                refreshTokenRotationTx,
                strictOtpService
        );
    }

    @Test
    void signupSmsOtpVerifiesConsumesSingleUseTokenAndStampsPhoneVerified() {
        OtpChallengeResponse challenge = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "024 123 4567"));

        assertThat(challenge.challengeId()).isNotNull();
        assertThat(challenge.maskedDestination()).isEqualTo("+233****567");
        assertThat(publishedEvents).hasSize(1);
        OtpChallengeIssuedEvent issued = (OtpChallengeIssuedEvent) publishedEvents.getFirst();
        assertThat(issued.destination()).isEqualTo("+233241234567");
        assertThat(issued.rawCode()).matches("^\\d{4}$");

        // Stored hash must NEVER equal raw 4-digit code
        OtpChallengeEntity stored = challenges.get(challenge.challengeId());
        assertThat(stored.getCodeHash()).hasSize(64).doesNotContain(issued.rawCode());

        OtpVerifyResponse verified = strictOtpService.verifyOtp(
                new OtpVerifyRequest(challenge.challengeId(), issued.rawCode()));
        assertThat(verified.verified()).isTrue();
        assertThat(verified.verificationToken()).isNotBlank();

        // Missing token rejected when requiredOnRegister=true
        UUID campusId = UUID.randomUUID();
        assertThatThrownBy(() -> strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Ama Mensah", "0241234567", "ama@digiyac.gh", "StrongPass1!", campusId)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Destination-swap attack (token verified for 0241234567 used with different phone) -> rejected
        assertThatThrownBy(() -> strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Ama Mensah", "+233249999999", "ama@digiyac.gh", "StrongPass1!", campusId, verified.verificationToken())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("does not match");

        // Matching phone (even in local 024... format) succeeds, normalizes to +233..., and marks phoneVerified=true
        AuthTokenResponse registered = strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Ama Mensah", "0241234567", "ama@digiyac.gh", "StrongPass1!", campusId, verified.verificationToken()));
        assertThat(registered.user().phone()).isEqualTo("+233241234567");
        assertThat(registered.user().phoneVerified()).isTrue();
        assertThat(registered.user().emailVerified()).isFalse();

        // Replaying the consumed verification token MUST fail
        assertThatThrownBy(() -> strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Second User", "+233241234568", "second@digiyac.gh", "StrongPass1!", campusId, verified.verificationToken())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("Invalid or expired verification token");
    }

    @Test
    void enforcesLockoutAfterFiveWrongCodesCooldownAndAntiPumpingBurstCap() {
        OtpChallengeResponse challenge = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.EMAIL, OtpPurpose.SIGNUP, "Kofi@Example.COM"));
        OtpChallengeIssuedEvent issued = (OtpChallengeIssuedEvent) publishedEvents.getFirst();
        String wrongCode = issued.rawCode().equals("0000") ? "9999" : "0000";

        // Immediate resend within 60s cooldown blocked with 429
        assertThatThrownBy(() -> strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.EMAIL, OtpPurpose.SIGNUP, "kofi@example.com")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        // 4 wrong attempts -> 400; 5th wrong attempt -> 429 locked
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> strictOtpService.verifyOtp(new OtpVerifyRequest(challenge.challengeId(), wrongCode)))
                    .isInstanceOf(DomainException.class)
                    .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThatThrownBy(() -> strictOtpService.verifyOtp(new OtpVerifyRequest(challenge.challengeId(), wrongCode)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        // Even the real code is rejected once locked
        assertThatThrownBy(() -> strictOtpService.verifyOtp(new OtpVerifyRequest(challenge.challengeId(), issued.rawCode())))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        // Anti-pumping burst cap: max 5 OTP requests per 15-minute window
        for (int i = 0; i < 4; i++) {
            currentInstant.set(currentInstant.get().plusSeconds(65));
            strictOtpService.requestOtp(new OtpRequestDto(OtpChannel.EMAIL, OtpPurpose.SIGNUP, "kofi@example.com"));
        }
        currentInstant.set(currentInstant.get().plusSeconds(65));
        assertThatThrownBy(() -> strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.EMAIL, OtpPurpose.SIGNUP, "kofi@example.com")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    @Test
    void rejectsControlCharactersAndExpiredChallenges() {
        assertThatThrownBy(() -> strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.EMAIL, OtpPurpose.SIGNUP, "bad\r\n@example.com")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        OtpChallengeResponse challenge = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233551112233"));
        OtpChallengeIssuedEvent issued = (OtpChallengeIssuedEvent) publishedEvents.getLast();

        // Advance past 10-minute OTP TTL
        currentInstant.set(currentInstant.get().plusSeconds(601));
        assertThatThrownBy(() -> strictOtpService.verifyOtp(new OtpVerifyRequest(challenge.challengeId(), issued.rawCode())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void preventsDuplicatePhoneRegistrationWithHyphensOrParenthesesAndRedactsSecretsInToString() {
        UUID campusId = UUID.randomUUID();
        OtpChallengeResponse first = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233241234567"));
        assertThat(acquiredLockKeys).contains("SIGNUP:+233241234567");

        OtpChallengeIssuedEvent issued1 = (OtpChallengeIssuedEvent) publishedEvents.getLast();
        assertThat(issued1.toString()).doesNotContain(issued1.rawCode()).doesNotContain("+233241234567");

        OtpVerifyRequest verifyReq = new OtpVerifyRequest(first.challengeId(), issued1.rawCode());
        assertThat(verifyReq.toString()).doesNotContain(issued1.rawCode());

        OtpVerifyResponse verified1 = strictOtpService.verifyOtp(verifyReq);
        assertThat(verified1.toString()).doesNotContain(verified1.verificationToken());

        strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Ama Mensah", "+233241234567", "ama@digiyac.gh", "StrongPass1!", campusId, verified1.verificationToken()));

        // Advance past cooldown and try registering the SAME number formatted with hyphens/parentheses
        currentInstant.set(currentInstant.get().plusSeconds(65));
        OtpChallengeResponse second = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "(024) 123-4567"));
        OtpChallengeIssuedEvent issued2 = (OtpChallengeIssuedEvent) publishedEvents.getLast();
        OtpVerifyResponse verified2 = strictOtpService.verifyOtp(new OtpVerifyRequest(second.challengeId(), issued2.rawCode()));

        assertThatThrownBy(() -> strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Duplicate User", "024-123-4567", "other@digiyac.gh", "StrongPass1!", campusId, verified2.verificationToken())))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void upgradesLightGuestAccountOnlyWithVerifiedSmsOtpAndRejectsEmailOnlyTakeover() {
        UUID campusId = UUID.randomUUID();
        AuthTokenResponse guest = strictIdentityService.guestCheckoutAuth(
                new GuestCheckoutRequest("Guest Ama", "024-777-8888", campusId));
        assertThat(guest.user().phone()).isEqualTo("+233247778888");
        assertThat(guest.user().accountTier()).isEqualTo(AccountTier.LIGHT);

        // EMAIL-only OTP cannot hijack or upgrade an existing LIGHT phone account
        OtpChallengeResponse emailChallenge = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.EMAIL, OtpPurpose.SIGNUP, "attacker@example.com"));
        OtpChallengeIssuedEvent emailIssued = (OtpChallengeIssuedEvent) publishedEvents.getLast();
        OtpVerifyResponse emailVerified = strictOtpService.verifyOtp(
                new OtpVerifyRequest(emailChallenge.challengeId(), emailIssued.rawCode()));

        assertThatThrownBy(() -> strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Attacker", "+233247778888", "attacker@example.com", "StrongPass1!", campusId, emailVerified.verificationToken())))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(users.get(guest.user().id()).getAccountTier()).isEqualTo(AccountTier.LIGHT);

        // Verified SMS OTP for the guest's exact phone cleanly upgrades the LIGHT account to STANDARD
        OtpChallengeResponse smsChallenge = strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "0247778888"));
        OtpChallengeIssuedEvent smsIssued = (OtpChallengeIssuedEvent) publishedEvents.getLast();
        OtpVerifyResponse smsVerified = strictOtpService.verifyOtp(
                new OtpVerifyRequest(smsChallenge.challengeId(), smsIssued.rawCode()));

        AuthTokenResponse upgraded = strictIdentityService.registerCustomer(new RegisterUserRequest(
                "Ama Upgraded", "024 777 8888", "ama.upgraded@digiyac.gh", "StrongPass1!", campusId, smsVerified.verificationToken()));
        assertThat(upgraded.user().id()).isEqualTo(guest.user().id());
        assertThat(upgraded.user().accountTier()).isEqualTo(AccountTier.STANDARD);
        assertThat(upgraded.user().phoneVerified()).isTrue();
        assertThat(upgraded.user().email()).isEqualTo("ama.upgraded@digiyac.gh");

        // Pre-upgrade guest JWT (ver=0) & refresh token MUST be invalidated to prevent session fixation
        assertThat(users.get(guest.user().id()).getTokenVersion()).isEqualTo(1L);
        assertThat(refreshTokenRotationTx.rotateRefreshToken(guest.refreshToken()))
                .isInstanceOf(RefreshTokenRotationTx.RotationOutcome.ReusedFamilyRevoked.class);
        // Newly issued post-upgrade refresh token still rotates cleanly
        assertThat(refreshTokenRotationTx.rotateRefreshToken(upgraded.refreshToken()))
                .isInstanceOf(RefreshTokenRotationTx.RotationOutcome.Rotated.class);
    }

    @Test
    void enforcesDailyAntiPumpingCapAcrossMultipleBurstWindows() {
        for (int burst = 0; burst < 3; burst++) {
            for (int i = 0; i < 5; i++) {
                strictOtpService.requestOtp(new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233201112233"));
                currentInstant.set(currentInstant.get().plusSeconds(65));
            }
            // Jump past 15-minute burst window (20 min)
            currentInstant.set(currentInstant.get().plusSeconds(1200));
        }

        // 16th request within 24 hours must be blocked by daily cap
        assertThatThrownBy(() -> strictOtpService.requestOtp(
                new OtpRequestDto(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233201112233")))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS))
                .hasMessageContaining("Daily verification code limit");
    }
}
