package com.digiyac.core.identity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.security.JwtTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private static final String SECRET = "super-secret-test-signing-key-32-bytes-minimum";

    @Test
    void issuesAndVerifiesValidToken() {
        Instant now = Instant.parse("2026-11-25T03:00:00Z");
        JwtTokenService service = new JwtTokenService(
                SECRET, 3600, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        UUID campusId = UUID.randomUUID();
        String token = service.issueToken(new AuthenticatedUser(userId, UserRole.CUSTOMER, campusId, "+233241234567"));

        AuthenticatedUser parsed = service.parseAndVerify(token);
        assertThat(parsed.userId()).isEqualTo(userId);
        assertThat(parsed.role()).isEqualTo(UserRole.CUSTOMER);
        assertThat(parsed.universityId()).isEqualTo(campusId);
        assertThat(parsed.phone()).isEqualTo("+233241234567");
    }

    @Test
    void rejectsTamperedOrExpiredToken() {
        Instant issuedAt = Instant.parse("2026-11-25T03:00:00Z");
        JwtTokenService issuer = new JwtTokenService(
                SECRET, 60, new ObjectMapper(), Clock.fixed(issuedAt, ZoneOffset.UTC));
        String token = issuer.issueToken(new AuthenticatedUser(UUID.randomUUID(), UserRole.CUSTOMER, null, "+233240000000"));

        String tampered = token.substring(0, token.length() - 2) + "xx";
        assertThatThrownBy(() -> issuer.parseAndVerify(tampered))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("Invalid JWT signature");

        JwtTokenService expiredChecker = new JwtTokenService(
                SECRET, 60, new ObjectMapper(), Clock.fixed(issuedAt.plusSeconds(120), ZoneOffset.UTC));
        assertThatThrownBy(() -> expiredChecker.parseAndVerify(token))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("expired");
    }
}
