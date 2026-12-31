package com.digiyac.core.identity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.security.JwtTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private static final String SECRET = "super-secret-test-signing-key-32-bytes-minimum";
    private static final String DEFAULT_DEV_SECRET = "change-this-to-a-long-random-256-bit-secret-in-local-dev";

    @Test
    void issuesAndVerifiesValidTokenWithoutPhonePiiClaim() {
        Instant now = Instant.parse("2026-11-25T03:00:00Z");
        JwtTokenService service = new JwtTokenService(
                SECRET, 3600, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        UUID campusId = UUID.randomUUID();
        String token = service.issueToken(new AuthenticatedUser(userId, UserRole.CUSTOMER, campusId, "+233241234567"));

        String decodedPayload = new String(
                Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        assertThat(decodedPayload).doesNotContain("\"phone\"");
        assertThat(decodedPayload).doesNotContain("+233241234567");

        AuthenticatedUser parsed = service.parseAndVerify(token);
        assertThat(parsed.userId()).isEqualTo(userId);
        assertThat(parsed.role()).isEqualTo(UserRole.CUSTOMER);
        assertThat(parsed.universityId()).isEqualTo(campusId);
        assertThat(parsed.phone()).isEmpty();

        String versionedToken = service.issueToken(
                new AuthenticatedUser(userId, UserRole.CUSTOMER, campusId, "+233241234567"), 3L);
        var claims = service.parseAndVerifyClaims(versionedToken);
        assertThat(claims.jti()).isNotBlank();
        assertThat(claims.tokenVersion()).isEqualTo(3L);
        assertThat(claims.issuedAt()).isEqualTo(now);
        assertThat(claims.expiresAt()).isEqualTo(now.plusSeconds(3600));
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

    @Test
    void blocksNonDevStartupWithDefaultOrBlankSecretAndAllowsLocalTestOrUniqueSecret() {
        MockEnvironment noProfile = new MockEnvironment();
        MockEnvironment prodProfile = new MockEnvironment();
        prodProfile.setActiveProfiles("prod");
        MockEnvironment mixedProdTestProfile = new MockEnvironment();
        mixedProdTestProfile.setActiveProfiles("prod", "test");

        assertThatThrownBy(() -> new JwtTokenService(DEFAULT_DEV_SECRET, 3600, new ObjectMapper(), noProfile))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production startup blocked");
        assertThatThrownBy(() -> new JwtTokenService("   ", 3600, new ObjectMapper(), prodProfile))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production startup blocked");
        assertThatThrownBy(() -> new JwtTokenService(DEFAULT_DEV_SECRET, 3600, new ObjectMapper(), prodProfile))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production startup blocked");
        assertThatThrownBy(() -> new JwtTokenService(DEFAULT_DEV_SECRET, 3600, new ObjectMapper(), mixedProdTestProfile))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production startup blocked");

        MockEnvironment localProfile = new MockEnvironment();
        localProfile.setActiveProfiles("local");
        MockEnvironment testProfile = new MockEnvironment();
        testProfile.setActiveProfiles("test");

        assertThat(new JwtTokenService(DEFAULT_DEV_SECRET, 3600, new ObjectMapper(), localProfile)).isNotNull();
        assertThat(new JwtTokenService(DEFAULT_DEV_SECRET, 3600, new ObjectMapper(), testProfile)).isNotNull();
        assertThat(new JwtTokenService(SECRET, 3600, new ObjectMapper(), prodProfile)).isNotNull();
    }
}
