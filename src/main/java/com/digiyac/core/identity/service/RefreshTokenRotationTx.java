package com.digiyac.core.identity.service;

import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.entity.AuthRefreshTokenEntity;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.repository.AuthRefreshTokenRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional boundary for opaque refresh-token issuance, atomic rotation with reuse detection,
 * and single-session revocation. Always acquires {@code PESSIMISTIC_WRITE} locks in strict global
 * order ({@code users} -> {@code auth_refresh_tokens}) to prevent deadlocks and PostgreSQL
 * {@code READ COMMITTED} snapshot-miss races against concurrent {@code logoutAll}/{@code confirmPasswordReset}.
 */
@Component
public class RefreshTokenRotationTx {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final int TOKEN_ENTROPY_BYTES = 32;

    private final AuthRefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;
    private final long refreshTtlSeconds;
    private final Clock clock;

    @Autowired
    public RefreshTokenRotationTx(
            AuthRefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            @Value("${digiyac.security.jwt.refresh-ttl-seconds:2592000}") long refreshTtlSeconds
    ) {
        this(refreshTokenRepository, userRepository, jwtTokenService, refreshTtlSeconds, Clock.systemUTC());
    }

    public RefreshTokenRotationTx(
            AuthRefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            long refreshTtlSeconds,
            Clock clock
    ) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
        this.jwtTokenService = jwtTokenService;
        this.refreshTtlSeconds = Math.max(60L, refreshTtlSeconds);
        this.clock = clock;
    }

    @Transactional
    public AuthTokenResponse issueSessionTokens(UserEntity user) {
        Instant now = clock.instant();
        String rawRefreshToken = generateOpaqueToken();
        AuthRefreshTokenEntity refreshEntity = new AuthRefreshTokenEntity(
                user.getId(),
                UUID.randomUUID(),
                sha256Hex(rawRefreshToken),
                now.plusSeconds(refreshTtlSeconds),
                now
        );
        refreshTokenRepository.save(refreshEntity);

        String accessToken = jwtTokenService.issueToken(user.toAuthenticatedUser(), user.getTokenVersion());
        return new AuthTokenResponse(
                accessToken,
                jwtTokenService.getAccessTtlSeconds(),
                rawRefreshToken,
                refreshTtlSeconds,
                user.toSummary()
        );
    }

    /**
     * Revokes every still-active refresh token belonging to {@code userId}.
     * Caller must hold the {@code users} row lock first to preserve global lock ordering
     * ({@code users} -> {@code auth_refresh_tokens}).
     */
    @Transactional
    public void revokeAllActiveTokensForUser(UUID userId) {
        if (userId == null) {
            return;
        }
        refreshTokenRepository.revokeAllActiveByUserId(userId, clock.instant());
    }

    @Transactional
    public RotationOutcome rotateRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return new RotationOutcome.Invalid();
        }
        String tokenHash = sha256Hex(rawRefreshToken.trim());

        // Scalar owner lookup avoids populating Hibernate L1 cache before acquiring global lock order: users -> token.
        Optional<UUID> ownerUserIdOpt = refreshTokenRepository.findUserIdByTokenHash(tokenHash);
        if (ownerUserIdOpt.isEmpty()) {
            return new RotationOutcome.Invalid();
        }
        UUID ownerUserId = ownerUserIdOpt.get();

        Optional<UserEntity> userOpt = userRepository.findByIdForUpdate(ownerUserId);
        Optional<AuthRefreshTokenEntity> lockedOpt = refreshTokenRepository.findByTokenHashForUpdate(tokenHash);
        if (lockedOpt.isEmpty()) {
            return new RotationOutcome.Invalid();
        }

        Instant now = clock.instant();
        AuthRefreshTokenEntity existing = lockedOpt.get();
        if (existing.getRevokedAt() != null) {
            // Replay/reuse detected under users lock: revoke every still-active token in this session family.
            refreshTokenRepository.revokeActiveByFamilyId(existing.getFamilyId(), now);
            return new RotationOutcome.ReusedFamilyRevoked();
        }

        if (!existing.getExpiresAt().isAfter(now)) {
            existing.revoke(now, null);
            refreshTokenRepository.save(existing);
            return new RotationOutcome.Expired();
        }

        if (userOpt.isEmpty()) {
            existing.revoke(now, null);
            refreshTokenRepository.save(existing);
            return new RotationOutcome.Invalid();
        }

        UserEntity user = userOpt.get();
        if (user.isSuspended()) {
            refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
            return new RotationOutcome.UserSuspended();
        }

        String nextRawToken = generateOpaqueToken();
        AuthRefreshTokenEntity nextEntity = refreshTokenRepository.save(new AuthRefreshTokenEntity(
                user.getId(),
                existing.getFamilyId(),
                sha256Hex(nextRawToken),
                now.plusSeconds(refreshTtlSeconds),
                now
        ));

        existing.revoke(now, nextEntity.getId());
        refreshTokenRepository.save(existing);

        String accessToken = jwtTokenService.issueToken(user.toAuthenticatedUser(), user.getTokenVersion());
        AuthTokenResponse response = new AuthTokenResponse(
                accessToken,
                jwtTokenService.getAccessTtlSeconds(),
                nextRawToken,
                refreshTtlSeconds,
                user.toSummary()
        );
        return new RotationOutcome.Rotated(response);
    }

    /**
     * Commits single-session refresh-token family revocation under the global {@code users} ->
     * {@code auth_refresh_tokens} lock order so it cannot roll back if a subsequent Redis call fails.
     */
    @Transactional
    public void revokeRefreshFamilyForUser(UUID currentUserId, String rawRefreshToken) {
        if (currentUserId == null || rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String tokenHash = sha256Hex(rawRefreshToken.trim());
        userRepository.findByIdForUpdate(currentUserId);
        Optional<AuthRefreshTokenEntity> tokenOpt = refreshTokenRepository.findByTokenHashForUpdate(tokenHash);
        if (tokenOpt.isPresent()) {
            AuthRefreshTokenEntity token = tokenOpt.get();
            if (token.getUserId().equals(currentUserId)) {
                refreshTokenRepository.revokeActiveByFamilyId(token.getFamilyId(), clock.instant());
            }
        }
    }

    /**
     * Durable PostgreSQL fallback if Redis is unavailable when revoking an access token on logout.
     */
    @Transactional
    public void bumpTokenVersionForUser(UUID currentUserId) {
        userRepository.findByIdForUpdate(currentUserId).ifPresent(user -> {
            user.incrementTokenVersion();
            userRepository.save(user);
        });
    }

    public static String generateOpaqueToken() {
        byte[] bytes = new byte[TOKEN_ENTROPY_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }

    public static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public sealed interface RotationOutcome {
        record Rotated(AuthTokenResponse response) implements RotationOutcome {}
        record Invalid() implements RotationOutcome {}
        record Expired() implements RotationOutcome {}
        record ReusedFamilyRevoked() implements RotationOutcome {}
        record UserSuspended() implements RotationOutcome {}
    }
}
