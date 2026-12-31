package com.digiyac.core.identity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.entity.AuthRefreshTokenEntity;
import com.digiyac.core.identity.entity.PasswordResetTokenEntity;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.event.PasswordResetRequestedEvent;
import com.digiyac.core.identity.repository.AuthRefreshTokenRepository;
import com.digiyac.core.identity.repository.PasswordResetTokenRepository;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtClaims;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.TokenRevocationPort;
import com.digiyac.core.identity.service.AuthSessionService;
import com.digiyac.core.identity.service.IdentityService;
import com.digiyac.core.identity.service.PasswordResetNotificationListener;
import com.digiyac.core.identity.service.RefreshTokenRotationTx;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthSessionServiceTest {

    private Map<UUID, UserEntity> users;
    private Map<UUID, AuthRefreshTokenEntity> refreshTokens;
    private Map<UUID, PasswordResetTokenEntity> resetTokens;
    private Set<String> revokedJtis;
    private boolean redisDownOnRevoke;
    private List<PasswordResetRequestedEvent> resetEvents;
    private AtomicReference<Instant> currentInstant;
    private PasswordEncoder passwordEncoder;
    private JwtTokenService jwtTokenService;
    private RefreshTokenRotationTx rotationTx;
    private IdentityService identityService;
    private AuthSessionService authSessionService;
    private UserEntity standardUser;
    private UserEntity otherUser;
    private UserEntity lightGuest;

    @BeforeEach
    void setUp() {
        users = new HashMap<>();
        refreshTokens = new HashMap<>();
        resetTokens = new HashMap<>();
        revokedJtis = new HashSet<>();
        redisDownOnRevoke = false;
        resetEvents = new ArrayList<>();
        currentInstant = new AtomicReference<>(Instant.parse("2026-12-31T12:00:00Z"));
        passwordEncoder = new BCryptPasswordEncoder();

        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(ZoneId zone) { return this; }
            @Override
            public Instant instant() { return currentInstant.get(); }
        };

        UserRepository userRepository = (UserRepository) Proxy.newProxyInstance(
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
                    case "findIdByPhone" -> users.values().stream()
                            .filter(u -> u.getPhone().equals(args[0]))
                            .map(UserEntity::getId)
                            .findFirst();
                    case "findByEmailIgnoreCase" -> users.values().stream()
                            .filter(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]))
                            .findFirst();
                    case "findIdByEmailIgnoreCase" -> users.values().stream()
                            .filter(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]))
                            .map(UserEntity::getId)
                            .findFirst();
                    case "existsByEmailIgnoreCase" -> users.values().stream()
                            .anyMatch(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                }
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
                    case "findUserIdByTokenHash" -> {
                        String hash = (String) args[0];
                        yield refreshTokens.values().stream()
                                .filter(t -> t.getTokenHash().equals(hash))
                                .map(AuthRefreshTokenEntity::getUserId)
                                .findFirst();
                    }
                    case "findByTokenHashForUpdate" -> {
                        String hash = (String) args[0];
                        yield refreshTokens.values().stream()
                                .filter(t -> t.getTokenHash().equals(hash))
                                .findFirst();
                    }
                    case "revokeActiveByFamilyId" -> {
                        UUID familyId = (UUID) args[0];
                        Instant revokedAt = (Instant) args[1];
                        int count = 0;
                        for (AuthRefreshTokenEntity t : refreshTokens.values()) {
                            if (t.getFamilyId().equals(familyId) && t.getRevokedAt() == null) {
                                t.revoke(revokedAt, null);
                                count++;
                            }
                        }
                        yield count;
                    }
                    case "revokeAllActiveByUserId" -> {
                        UUID userId = (UUID) args[0];
                        Instant revokedAt = (Instant) args[1];
                        int count = 0;
                        for (AuthRefreshTokenEntity t : refreshTokens.values()) {
                            if (t.getUserId().equals(userId) && t.getRevokedAt() == null) {
                                t.revoke(revokedAt, null);
                                count++;
                            }
                        }
                        yield count;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        PasswordResetTokenRepository resetRepo = (PasswordResetTokenRepository) Proxy.newProxyInstance(
                PasswordResetTokenRepository.class.getClassLoader(),
                new Class<?>[]{PasswordResetTokenRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        PasswordResetTokenEntity t = (PasswordResetTokenEntity) args[0];
                        if (t.getId() == null) t.setIdForTest(UUID.randomUUID());
                        resetTokens.put(t.getId(), t);
                        yield t;
                    }
                    case "findUserIdByTokenHash" -> {
                        String hash = (String) args[0];
                        yield resetTokens.values().stream()
                                .filter(t -> t.getTokenHash().equals(hash))
                                .map(PasswordResetTokenEntity::getUserId)
                                .findFirst();
                    }
                    case "findByTokenHashForUpdate" -> {
                        String hash = (String) args[0];
                        yield resetTokens.values().stream()
                                .filter(t -> t.getTokenHash().equals(hash))
                                .findFirst();
                    }
                    case "findTopByUserIdOrderByCreatedAtDesc" -> {
                        UUID userId = (UUID) args[0];
                        yield resetTokens.values().stream()
                                .filter(t -> t.getUserId().equals(userId))
                                .max(Comparator.comparing(PasswordResetTokenEntity::getCreatedAt));
                    }
                    case "markAllUnusedAsUsed" -> {
                        UUID userId = (UUID) args[0];
                        Instant usedAt = (Instant) args[1];
                        int count = 0;
                        for (PasswordResetTokenEntity t : resetTokens.values()) {
                            if (t.getUserId().equals(userId) && t.getUsedAt() == null) {
                                t.markUsed(usedAt);
                                count++;
                            }
                        }
                        yield count;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        RunnerProfileRepository runnerRepo = (RunnerProfileRepository) Proxy.newProxyInstance(
                RunnerProfileRepository.class.getClassLoader(),
                new Class<?>[]{RunnerProfileRepository.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        jwtTokenService = new JwtTokenService(
                "super-secret-test-signing-key-32-bytes-minimum",
                900,
                new ObjectMapper(),
                mutableClock
        );

        TokenRevocationPort revocationPort = new TokenRevocationPort() {
            @Override
            public void revokeAccessToken(String jti, Instant expiresAt) {
                if (redisDownOnRevoke) {
                    throw new RuntimeException("Redis unreachable");
                }
                revokedJtis.add(jti);
            }

            @Override
            public boolean isJtiRevoked(String jti) {
                return revokedJtis.contains(jti);
            }
        };

        ApplicationEventPublisher publisher = event -> {
            if (event instanceof PasswordResetRequestedEvent resetEvent) {
                resetEvents.add(resetEvent);
            }
        };

        rotationTx = new RefreshTokenRotationTx(refreshRepo, userRepository, jwtTokenService, 2_592_000L, mutableClock);
        identityService = new IdentityService(userRepository, runnerRepo, passwordEncoder, jwtTokenService, publisher, rotationTx);
        authSessionService = new AuthSessionService(
                rotationTx, refreshRepo, resetRepo, userRepository, passwordEncoder,
                jwtTokenService, revocationPort, publisher, 900L, 60L, mutableClock
        );

        UUID campusId = UUID.randomUUID();
        standardUser = userRepository.save(new UserEntity(
                campusId, "Ama Mensah", "+233241000001", "ama@digiyac.gh",
                passwordEncoder.encode("OldPassword123!"), UserRole.CUSTOMER, AccountTier.STANDARD));
        otherUser = userRepository.save(new UserEntity(
                campusId, "Kofi Owusu", "+233241000002", "kofi@digiyac.gh",
                passwordEncoder.encode("OtherPass123!"), UserRole.CUSTOMER, AccountTier.STANDARD));
        lightGuest = userRepository.save(new UserEntity(
                campusId, "Guest Sender", "+233241000003", null, null, UserRole.CUSTOMER, AccountTier.LIGHT));
    }

    @Test
    void rotatesRefreshTokenAndRevokesEntireFamilyOnReuseDetection() {
        AuthTokenResponse initial = rotationTx.issueSessionTokens(standardUser);
        assertThat(initial.expiresInSeconds()).isEqualTo(900L);
        assertThat(initial.refreshToken()).isNotBlank();
        assertThat(initial.refreshExpiresInSeconds()).isEqualTo(2_592_000L);

        // Rotate once -> old token revoked, new token active in same family
        AuthTokenResponse rotated = authSessionService.refreshWithToken(initial.refreshToken());
        assertThat(rotated.refreshToken()).isNotBlank().isNotEqualTo(initial.refreshToken());
        assertThat(rotated.accessToken()).isNotBlank().isNotEqualTo(initial.accessToken());

        // Replaying the already-rotated initial token MUST fail 401 AND revoke the entire family
        assertThatThrownBy(() -> authSessionService.refreshWithToken(initial.refreshToken()))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED))
                .hasMessageContaining("revoked");

        // Now even the previously active rotated token in that family is revoked!
        assertThatThrownBy(() -> authSessionService.refreshWithToken(rotated.refreshToken()))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void rejectsExpiredRefreshTokenAndSuspendedUser() {
        AuthTokenResponse session = rotationTx.issueSessionTokens(standardUser);

        // Advance past 30 days
        currentInstant.set(currentInstant.get().plusSeconds(2_592_001L));
        assertThatThrownBy(() -> authSessionService.refreshWithToken(session.refreshToken()))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED))
                .hasMessageContaining("expired");

        // Fresh session for suspended user revokes all tokens and throws 403
        AuthTokenResponse fresh = rotationTx.issueSessionTokens(standardUser);
        standardUser.setSuspendedForTest(true);
        assertThatThrownBy(() -> authSessionService.refreshWithToken(fresh.refreshToken()))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(refreshTokens.values().stream()
                .filter(t -> t.getUserId().equals(standardUser.getId()))
                .allMatch(t -> t.getRevokedAt() != null)).isTrue();
    }

    @Test
    void singleSessionLogoutRevokesOwnFamilyAndJtiWithoutAffectingOtherDevicesOrUsers() {
        AuthTokenResponse deviceA = rotationTx.issueSessionTokens(standardUser);
        AuthTokenResponse deviceB = rotationTx.issueSessionTokens(standardUser);
        AuthTokenResponse victimSession = rotationTx.issueSessionTokens(otherUser);

        // Attempting to pass another user's refresh token to logout must NOT revoke the victim's session
        authSessionService.logout(standardUser.getId(), deviceA.accessToken(), victimSession.refreshToken());
        assertThat(authSessionService.refreshWithToken(victimSession.refreshToken()).accessToken()).isNotBlank();

        // Logout deviceA properly
        JwtClaims deviceAClaims = jwtTokenService.parseAndVerifyClaims(deviceA.accessToken());
        authSessionService.logout(standardUser.getId(), deviceA.accessToken(), deviceA.refreshToken());

        assertThat(revokedJtis).contains(deviceAClaims.jti());
        assertThatThrownBy(() -> authSessionService.refreshWithToken(deviceA.refreshToken()))
                .isInstanceOf(DomainException.class);

        // Device B stays active!
        assertThat(authSessionService.refreshWithToken(deviceB.refreshToken()).accessToken()).isNotBlank();
    }

    @Test
    void logoutCommitsRefreshRevocationAndFallsBackToTokenVersionBumpWhenRedisFails() {
        AuthTokenResponse session = rotationTx.issueSessionTokens(standardUser);
        assertThat(standardUser.getTokenVersion()).isEqualTo(0L);

        redisDownOnRevoke = true;
        authSessionService.logout(standardUser.getId(), session.accessToken(), session.refreshToken());

        // Refresh family was revoked AND durable token_version bumped so access JWT stays revoked when Redis recovers
        assertThat(standardUser.getTokenVersion()).isEqualTo(1L);
        assertThatThrownBy(() -> authSessionService.refreshWithToken(session.refreshToken()))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> identityService.requireActiveUserForSession(standardUser.getId(), 0L))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void logoutAllBumpsTokenVersionAndRevokesAllDevices() {
        AuthTokenResponse deviceA = rotationTx.issueSessionTokens(standardUser);
        AuthTokenResponse deviceB = rotationTx.issueSessionTokens(standardUser);
        JwtClaims beforeLogout = jwtTokenService.parseAndVerifyClaims(deviceA.accessToken());
        assertThat(beforeLogout.tokenVersion()).isEqualTo(0L);

        authSessionService.logoutAll(standardUser.getId(), deviceA.accessToken());

        assertThat(standardUser.getTokenVersion()).isEqualTo(1L);
        assertThat(revokedJtis).contains(beforeLogout.jti());

        // Old JWT version (0) is now rejected by IdentityFacade.requireActiveUserForSession
        assertThatThrownBy(() -> identityService.requireActiveUserForSession(standardUser.getId(), 0L))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        // Both refresh token families are revoked
        assertThatThrownBy(() -> authSessionService.refreshWithToken(deviceA.refreshToken()))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> authSessionService.refreshWithToken(deviceB.refreshToken()))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void passwordResetPreventsEnumerationEnforcesCooldownAndRevokesAllSessions() throws NoSuchMethodException {
        AuthTokenResponse activeSession = rotationTx.issueSessionTokens(standardUser);

        // Unknown, LIGHT guest, and suspended accounts silently succeed with zero tokens/events
        authSessionService.requestPasswordReset("nobody@digiyac.gh");
        authSessionService.requestPasswordReset(lightGuest.getPhone());
        otherUser.setSuspendedForTest(true);
        authSessionService.requestPasswordReset(otherUser.getEmail());
        assertThat(resetTokens).isEmpty();
        assertThat(resetEvents).isEmpty();

        // Standard active user receives reset token (stored hashed only)
        authSessionService.requestPasswordReset("AMA@DIGIYAC.GH");
        assertThat(resetTokens).hasSize(1);
        assertThat(resetEvents).hasSize(1);
        String rawToken1 = resetEvents.getFirst().rawToken();
        assertThat(resetEvents.getFirst().toString()).doesNotContain(rawToken1).contains("[REDACTED]");
        assertThat(resetTokens.values().iterator().next().getTokenHash())
                .isNotEqualTo(rawToken1)
                .isEqualTo(RefreshTokenRotationTx.sha256Hex(rawToken1));

        // Cooldown prevents spamming within 60s
        currentInstant.set(currentInstant.get().plusSeconds(30));
        authSessionService.requestPasswordReset(standardUser.getPhone());
        assertThat(resetEvents).hasSize(1);

        // After 61s cooldown, new token supersedes old token
        currentInstant.set(currentInstant.get().plusSeconds(31));
        authSessionService.requestPasswordReset(standardUser.getEmail());
        assertThat(resetEvents).hasSize(2);
        String rawToken2 = resetEvents.get(1).rawToken();

        // Old token1 is now unusable
        assertThatThrownBy(() -> authSessionService.confirmPasswordReset(rawToken1, "NewStrongPass1!"))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Rejects NUL byte or >72 UTF-8 bytes
        assertThatThrownBy(() -> authSessionService.confirmPasswordReset(rawToken2, "ValidPass\u0000123"))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> authSessionService.confirmPasswordReset(rawToken2, "\uD83D\uDCE6".repeat(20)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Confirm reset with rawToken2 succeeds, bumps tokenVersion, changes password, revokes all refresh tokens
        authSessionService.confirmPasswordReset(rawToken2, "BrandNewPass99!");
        assertThat(passwordEncoder.matches("BrandNewPass99!", standardUser.getPasswordHash())).isTrue();
        assertThat(standardUser.getTokenVersion()).isEqualTo(1L);
        assertThatThrownBy(() -> authSessionService.refreshWithToken(activeSession.refreshToken()))
                .isInstanceOf(DomainException.class);

        // Replaying rawToken2 fails (single-use)
        assertThatThrownBy(() -> authSessionService.confirmPasswordReset(rawToken2, "AnotherPass99!"))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Verify listener dispatches strictly AFTER_COMMIT
        Method listenerMethod = PasswordResetNotificationListener.class
                .getMethod("onPasswordResetRequested", PasswordResetRequestedEvent.class);
        TransactionalEventListener annotation = listenerMethod.getAnnotation(TransactionalEventListener.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
    }
}
