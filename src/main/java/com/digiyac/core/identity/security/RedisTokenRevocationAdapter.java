package com.digiyac.core.identity.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Redis-backed single-token revocation blocklist using bounded TTL keys.
 * Fails closed if Redis cannot be reached during revocation checks so logged-out
 * access tokens cannot silently regain access during an outage.
 */
@Component
public class RedisTokenRevocationAdapter implements TokenRevocationPort {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenRevocationAdapter.class);
    private static final String REVOKED_JTI_PREFIX = "digiyac:auth:revoked-jti:";

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;

    @Autowired
    public RedisTokenRevocationAdapter(StringRedisTemplate redisTemplate) {
        this(redisTemplate, Clock.systemUTC());
    }

    public RedisTokenRevocationAdapter(StringRedisTemplate redisTemplate, Clock clock) {
        this.redisTemplate = redisTemplate;
        this.clock = clock;
    }

    @Override
    public void revokeAccessToken(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank() || expiresAt == null) {
            return;
        }
        Duration remaining = Duration.between(clock.instant(), expiresAt);
        if (remaining.isZero() || remaining.isNegative()) {
            return;
        }
        // Small clock-skew buffer so a token near expiry stays blocked until strictly invalid.
        Duration ttl = remaining.plusSeconds(5);
        redisTemplate.opsForValue().set(key(jti), "1", ttl);
    }

    @Override
    public boolean isJtiRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(key(jti)));
        } catch (RuntimeException ex) {
            log.error("Redis token revocation lookup failed; failing closed for jti={}: {}", jti, ex.getMessage());
            return true;
        }
    }

    private static String key(String jti) {
        return REVOKED_JTI_PREFIX + jti;
    }
}
