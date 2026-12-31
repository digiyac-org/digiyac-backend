package com.digiyac.core.identity.security;

import java.time.Instant;

/**
 * Port for per-JWT revocation checks (single-session logout blocklist backed by Redis).
 */
public interface TokenRevocationPort {

    /**
     * Marks a specific JWT ID ({@code jti}) as revoked until its natural expiry.
     */
    void revokeAccessToken(String jti, Instant expiresAt);

    /**
     * Returns {@code true} if the given JWT ID has been revoked (or if revocation state cannot be verified safely).
     */
    boolean isJtiRevoked(String jti);
}
