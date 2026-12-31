package com.digiyac.core.identity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.security.JwtAuthenticationFilter;
import com.digiyac.core.identity.security.JwtClaims;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.RedisTokenRevocationAdapter;
import com.digiyac.core.identity.security.TokenRevocationPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsRevokedJtiAndStaleTokenVersionInHttpFilter() throws Exception {
        Instant now = Instant.parse("2026-12-31T12:00:00Z");
        JwtTokenService jwtService = new JwtTokenService(
                "super-secret-test-signing-key-32-bytes-minimum", 900, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        UUID campusId = UUID.randomUUID();
        AtomicLong activeTokenVersion = new AtomicLong(0L);
        Set<String> revokedJtis = new HashSet<>();

        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID id) {
                return new UserSummary(id, campusId, "Ama", "+233240000001", "ama@digiyac.gh",
                        UserRole.CUSTOMER, AccountTier.STANDARD, false);
            }

            @Override
            public UserSummary requireActiveUserForSession(UUID id, long tokenVersion) {
                if (tokenVersion != activeTokenVersion.get()) {
                    throw DomainException.unauthorized("Session has been revoked");
                }
                return requireActiveUser(id);
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
                throw new UnsupportedOperationException();
            }
        };

        TokenRevocationPort revocationPort = new TokenRevocationPort() {
            @Override
            public void revokeAccessToken(String jti, Instant expiresAt) {
                revokedJtis.add(jti);
            }

            @Override
            public boolean isJtiRevoked(String jti) {
                return revokedJtis.contains(jti);
            }
        };

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, identityFacade, revocationPort);
        String token = jwtService.issueToken(new AuthenticatedUser(userId, UserRole.CUSTOMER, campusId, "+233240000001"), 0L);
        JwtClaims claims = jwtService.parseAndVerifyClaims(token);

        // 1. Valid token authenticates
        MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        req1.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        filter.doFilter(req1, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        SecurityContextHolder.clearContext();

        // 2. Revoking jti blocks the token immediately
        revocationPort.revokeAccessToken(claims.jti(), claims.expiresAt());
        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        req2.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        filter.doFilter(req2, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 3. Clearing jti blocklist but bumping tokenVersion (logout-all / password reset) still blocks the token
        revokedJtis.clear();
        activeTokenVersion.set(1L);
        MockHttpServletRequest req3 = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        req3.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        filter.doFilter(req3, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void redisTokenRevocationAdapterSetsTtlAndFailsClosedOnRedisOutage() {
        Instant now = Instant.parse("2026-12-31T12:00:00Z");
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        RedisTokenRevocationAdapter adapter = new RedisTokenRevocationAdapter(
                redisTemplate, Clock.fixed(now, ZoneOffset.UTC));

        // Positive TTL stores key with 5s buffer
        adapter.revokeAccessToken("jti-123", now.plusSeconds(300));
        verify(valueOps).set("digiyac:auth:revoked-jti:jti-123", "1", Duration.ofSeconds(305));

        // Already-expired token is not written with any TTL
        adapter.revokeAccessToken("jti-expired", now.minusSeconds(10));
        verify(valueOps, never()).set(eq("digiyac:auth:revoked-jti:jti-expired"), anyString(), any(Duration.class));

        // Redis outage fails closed (treats token as revoked)
        when(redisTemplate.hasKey(anyString())).thenThrow(new RuntimeException("Redis down"));
        assertThat(adapter.isJtiRevoked("jti-123")).isTrue();
    }
}
