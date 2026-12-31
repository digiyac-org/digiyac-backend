package com.digiyac.core.identity.security;

import com.digiyac.core.identity.AuthenticatedUser;

import java.time.Instant;

/**
 * Verified claims extracted from an access JWT, including session revocation metadata.
 */
public record JwtClaims(
        AuthenticatedUser user,
        String jti,
        long tokenVersion,
        Instant issuedAt,
        Instant expiresAt
) {
}
