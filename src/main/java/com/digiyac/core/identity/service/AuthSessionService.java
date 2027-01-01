package com.digiyac.core.identity.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.entity.PasswordResetTokenEntity;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.event.PasswordResetRequestedEvent;
import com.digiyac.core.identity.repository.AuthRefreshTokenRepository;
import com.digiyac.core.identity.repository.PasswordResetTokenRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtClaims;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.TokenRevocationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates rotating refresh tokens, Redis/DB session revocation (single-device and global),
 * and self-service password reset without account enumeration.
 */
@Service
public class AuthSessionService {

    private static final Logger log = LoggerFactory.getLogger(AuthSessionService.class);
    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;

    private final RefreshTokenRotationTx refreshTokenRotationTx;
    private final AuthRefreshTokenRepository refreshTokenRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final TokenRevocationPort tokenRevocationPort;
    private final ApplicationEventPublisher eventPublisher;
    private final long passwordResetTtlSeconds;
    private final long passwordResetCooldownSeconds;
    private final Clock clock;

    @Autowired
    public AuthSessionService(
            RefreshTokenRotationTx refreshTokenRotationTx,
            AuthRefreshTokenRepository refreshTokenRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            TokenRevocationPort tokenRevocationPort,
            ApplicationEventPublisher eventPublisher,
            @Value("${digiyac.security.password-reset.ttl-seconds:900}") long passwordResetTtlSeconds,
            @Value("${digiyac.security.password-reset.cooldown-seconds:60}") long passwordResetCooldownSeconds
    ) {
        this(
                refreshTokenRotationTx,
                refreshTokenRepository,
                passwordResetTokenRepository,
                userRepository,
                passwordEncoder,
                jwtTokenService,
                tokenRevocationPort,
                eventPublisher,
                passwordResetTtlSeconds,
                passwordResetCooldownSeconds,
                Clock.systemUTC()
        );
    }

    public AuthSessionService(
            RefreshTokenRotationTx refreshTokenRotationTx,
            AuthRefreshTokenRepository refreshTokenRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            TokenRevocationPort tokenRevocationPort,
            ApplicationEventPublisher eventPublisher,
            long passwordResetTtlSeconds,
            long passwordResetCooldownSeconds,
            Clock clock
    ) {
        this.refreshTokenRotationTx = refreshTokenRotationTx;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.tokenRevocationPort = tokenRevocationPort;
        this.eventPublisher = eventPublisher;
        this.passwordResetTtlSeconds = Math.max(60L, passwordResetTtlSeconds);
        this.passwordResetCooldownSeconds = Math.max(0L, passwordResetCooldownSeconds);
        this.clock = clock;
    }

    /**
     * Intentionally non-transactional: delegates atomic rotation & compromise family revocation
     * to {@link RefreshTokenRotationTx} so revocations commit before throwing 401/403.
     */
    public AuthTokenResponse refreshWithToken(String rawRefreshToken) {
        RefreshTokenRotationTx.RotationOutcome outcome = refreshTokenRotationTx.rotateRefreshToken(rawRefreshToken);
        return switch (outcome) {
            case RefreshTokenRotationTx.RotationOutcome.Rotated rotated -> rotated.response();
            case RefreshTokenRotationTx.RotationOutcome.ReusedFamilyRevoked ignored ->
                    throw DomainException.unauthorized("Refresh token has been revoked; please sign in again");
            case RefreshTokenRotationTx.RotationOutcome.Expired ignored ->
                    throw DomainException.unauthorized("Refresh token expired; please sign in again");
            case RefreshTokenRotationTx.RotationOutcome.UserSuspended ignored ->
                    throw DomainException.forbidden("User account is suspended");
            case RefreshTokenRotationTx.RotationOutcome.Invalid ignored ->
                    throw DomainException.unauthorized("Invalid refresh token");
        };
    }

    /**
     * Intentionally non-transactional: commits PostgreSQL refresh-family revocation first via
     * {@link RefreshTokenRotationTx#revokeRefreshFamilyForUser}, then blocklists the current
     * access JWT {@code jti} in Redis. If Redis is unreachable, falls back to bumping
     * {@code users.token_version} in PostgreSQL so logout never silently fails or rolls back.
     */
    public void logout(UUID currentUserId, String bearerToken, String rawRefreshToken) {
        if (currentUserId == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        refreshTokenRotationTx.revokeRefreshFamilyForUser(currentUserId, rawRefreshToken);
        try {
            revokeCurrentAccessTokenIfPresent(currentUserId, bearerToken);
        } catch (RuntimeException ex) {
            log.warn("Redis jti revocation failed during logout for user {}; falling back to token_version bump: {}",
                    currentUserId, ex.getMessage());
            refreshTokenRotationTx.bumpTokenVersionForUser(currentUserId);
        }
    }

    @Transactional
    public void logoutAll(UUID currentUserId, String bearerToken) {
        if (currentUserId == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        UserEntity user = userRepository.findByIdForUpdate(currentUserId)
                .orElseThrow(() -> DomainException.notFound("User not found"));
        Instant now = clock.instant();

        user.incrementTokenVersion();
        userRepository.save(user);
        refreshTokenRepository.revokeAllActiveByUserId(currentUserId, now);
        try {
            revokeCurrentAccessTokenIfPresent(currentUserId, bearerToken);
        } catch (RuntimeException ignored) {
            // PostgreSQL token_version bump already invalidates every access token globally.
        }
    }

    /**
     * Always completes silently without throwing on unknown/suspended/LIGHT accounts
     * to prevent account enumeration. Locks the {@code users} row before checking cooldown
     * so concurrent reset requests cannot bypass cooldown or leave multiple unused tokens.
     */
    @Transactional
    public void requestPasswordReset(String rawIdentifier) {
        if (rawIdentifier == null || rawIdentifier.isBlank()) {
            return;
        }
        String trimmed = rawIdentifier.trim();
        Optional<UUID> userIdOpt = trimmed.contains("@")
                ? userRepository.findIdByEmailIgnoreCase(IdentityService.normalizeEmail(trimmed))
                : userRepository.findIdByPhone(IdentityService.normalizePhoneForLookup(trimmed));

        if (userIdOpt.isEmpty()) {
            return;
        }
        Optional<UserEntity> lockedOpt = userRepository.findByIdForUpdate(userIdOpt.get());
        if (lockedOpt.isEmpty()) {
            return;
        }
        UserEntity user = lockedOpt.get();
        if (user.isSuspended() || user.getAccountTier() != AccountTier.STANDARD) {
            return;
        }

        Instant now = clock.instant();
        if (passwordResetCooldownSeconds > 0) {
            Optional<PasswordResetTokenEntity> latest = passwordResetTokenRepository
                    .findTopByUserIdOrderByCreatedAtDesc(user.getId());
            if (latest.isPresent()
                    && latest.get().getUsedAt() == null
                    && latest.get().getCreatedAt().plusSeconds(passwordResetCooldownSeconds).isAfter(now)) {
                return;
            }
        }

        passwordResetTokenRepository.markAllUnusedAsUsed(user.getId(), now);

        String rawToken = RefreshTokenRotationTx.generateOpaqueToken();
        Instant expiresAt = now.plusSeconds(passwordResetTtlSeconds);
        PasswordResetTokenEntity entity = new PasswordResetTokenEntity(
                user.getId(),
                RefreshTokenRotationTx.sha256Hex(rawToken),
                expiresAt,
                now
        );
        passwordResetTokenRepository.save(entity);

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new PasswordResetRequestedEvent(
                    user.getId(),
                    user.getEmail(),
                    user.getPhone(),
                    rawToken,
                    expiresAt
            ));
        }
    }

    /**
     * Acquires global lock order ({@code users} -> {@code password_reset_tokens} -> {@code auth_refresh_tokens})
     * so concurrent logins or refresh rotations cannot survive a password reset.
     */
    @Transactional
    public void confirmPasswordReset(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token");
        }
        validatePasswordForBcrypt(newPassword);

        String tokenHash = RefreshTokenRotationTx.sha256Hex(rawToken.trim());
        UUID ownerUserId = passwordResetTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token"));

        UserEntity user = userRepository.findByIdForUpdate(ownerUserId)
                .orElseThrow(() -> new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token"));
        PasswordResetTokenEntity resetToken = passwordResetTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token"));

        Instant now = clock.instant();
        if (resetToken.getUsedAt() != null || !resetToken.getExpiresAt().isAfter(now)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token");
        }
        if (user.isSuspended()) {
            throw DomainException.forbidden("User account is suspended");
        }
        if (user.getAccountTier() != AccountTier.STANDARD) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Password reset is not available for this account");
        }

        resetToken.markUsed(now);
        passwordResetTokenRepository.save(resetToken);

        user.changePassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        passwordResetTokenRepository.markAllUnusedAsUsed(user.getId(), now);
        // Immediately invalidate every active refresh token across all devices under the users lock.
        refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
    }

    private void revokeCurrentAccessTokenIfPresent(UUID currentUserId, String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank() || tokenRevocationPort == null) {
            return;
        }
        JwtClaims claims;
        try {
            claims = jwtTokenService.parseAndVerifyClaims(bearerToken);
        } catch (DomainException ignored) {
            // Already expired or invalid; nothing to blocklist.
            return;
        }
        if (claims.jti() != null && currentUserId.equals(claims.user().userId())) {
            tokenRevocationPort.revokeAccessToken(claims.jti(), claims.expiresAt());
        }
    }

    private static void validatePasswordForBcrypt(String newPassword) {
        if (newPassword == null || newPassword.length() < 8) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Password must be at least 8 characters");
        }
        if (newPassword.indexOf('\0') >= 0) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Password contains unsupported characters");
        }
        if (newPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Password exceeds maximum allowed byte length");
        }
    }
}
