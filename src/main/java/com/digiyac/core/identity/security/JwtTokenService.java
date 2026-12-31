package com.digiyac.core.identity.security;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.UserRole;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Stateless RFC 7519 HS256 JWT token issuer and verifier using JDK HMAC-SHA256.
 * Embeds {@code jti} (per-token revocation) and {@code ver} (per-user session version).
 */
@Service
public class JwtTokenService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final String DEFAULT_DEV_SECRET = "change-this-to-a-long-random-256-bit-secret-in-local-dev";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final byte[] secretBytes;
    private final long accessTtlSeconds;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public JwtTokenService(
            @Value("${digiyac.security.jwt.secret}") String secret,
            @Value("${digiyac.security.jwt.access-ttl-seconds:900}") long accessTtlSeconds,
            ObjectMapper objectMapper,
            Environment environment
    ) {
        this(secret, accessTtlSeconds, objectMapper, Clock.systemUTC(), environment);
    }

    public JwtTokenService(String secret, long accessTtlSeconds, ObjectMapper objectMapper) {
        this(secret, accessTtlSeconds, objectMapper, Clock.systemUTC(), null);
    }

    public JwtTokenService(String secret, long accessTtlSeconds, ObjectMapper objectMapper, Clock clock) {
        this(secret, accessTtlSeconds, objectMapper, clock, null);
    }

    public JwtTokenService(
            String secret,
            long accessTtlSeconds,
            ObjectMapper objectMapper,
            Clock clock,
            Environment environment
    ) {
        if (environment != null) {
            boolean isProd = Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile));
            boolean isDevOrTest = !isProd && Arrays.stream(environment.getActiveProfiles())
                    .anyMatch(profile -> "local".equalsIgnoreCase(profile) || "test".equalsIgnoreCase(profile));
            if (!isDevOrTest && (secret == null || secret.isBlank() || DEFAULT_DEV_SECRET.equals(secret.trim()))) {
                throw new IllegalStateException(
                        "Production startup blocked: JWT_SECRET must be set to a unique high-entropy secret");
            }
        }
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.accessTtlSeconds = accessTtlSeconds;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public long getAccessTtlSeconds() {
        return accessTtlSeconds;
    }

    public String issueToken(AuthenticatedUser user) {
        return issueToken(user, 0L);
    }

    public String issueToken(AuthenticatedUser user, long tokenVersion) {
        Instant now = clock.instant();
        long iat = now.getEpochSecond();
        long exp = iat + accessTtlSeconds;

        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("sub", user.userId().toString());
        payload.put("role", user.role().name());
        payload.put("ver", Math.max(0L, tokenVersion));
        if (user.universityId() != null) {
            payload.put("uid", user.universityId().toString());
        }
        payload.put("iat", iat);
        payload.put("exp", exp);

        try {
            String encodedHeader = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
            String encodedPayload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
            String signingInput = encodedHeader + "." + encodedPayload;
            String signature = URL_ENCODER.encodeToString(sign(signingInput));
            return signingInput + "." + signature;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to issue JWT token", ex);
        }
    }

    public AuthenticatedUser parseAndVerify(String token) {
        return parseAndVerifyClaims(token).user();
    }

    public JwtClaims parseAndVerifyClaims(String token) {
        if (token == null || token.isBlank()) {
            throw DomainException.unauthorized("Missing bearer token");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw DomainException.unauthorized("Malformed JWT token");
        }

        try {
            Map<String, Object> header = objectMapper.readValue(URL_DECODER.decode(parts[0]), MAP_TYPE);
            if (!"HS256".equals(header.get("alg"))) {
                throw DomainException.unauthorized("Unsupported JWT algorithm");
            }

            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = sign(signingInput);
            byte[] actualSig = URL_DECODER.decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                throw DomainException.unauthorized("Invalid JWT signature");
            }

            Map<String, Object> claims = objectMapper.readValue(URL_DECODER.decode(parts[1]), MAP_TYPE);
            long exp = parseIntegralClaim(claims.get("exp"), "exp", false);
            if (clock.instant().getEpochSecond() >= exp) {
                throw DomainException.unauthorized("JWT token expired");
            }

            long iat = claims.containsKey("iat") && claims.get("iat") != null
                    ? parseIntegralClaim(claims.get("iat"), "iat", true)
                    : 0L;
            UUID userId = UUID.fromString(String.valueOf(claims.get("sub")));
            UserRole role = UserRole.valueOf(String.valueOf(claims.get("role")));
            Object rawUid = claims.get("uid");
            UUID universityId = rawUid != null ? UUID.fromString(String.valueOf(rawUid)) : null;

            String jti = null;
            if (claims.containsKey("jti") && claims.get("jti") != null) {
                String rawJti = String.valueOf(claims.get("jti")).trim();
                if (rawJti.isEmpty()) {
                    throw DomainException.unauthorized("Invalid JWT jti claim");
                }
                jti = rawJti;
            }

            long tokenVersion = 0L;
            if (claims.containsKey("ver") && claims.get("ver") != null) {
                tokenVersion = parseIntegralClaim(claims.get("ver"), "ver", true);
            }

            AuthenticatedUser user = new AuthenticatedUser(userId, role, universityId, "");
            return new JwtClaims(user, jti, tokenVersion, Instant.ofEpochSecond(iat), Instant.ofEpochSecond(exp));
        } catch (DomainException ex) {
            throw ex;
        } catch (Exception ex) {
            throw DomainException.unauthorized("Invalid JWT token");
        }
    }

    private static long parseIntegralClaim(Object raw, String name, boolean requireNonNegative) {
        if (!(raw instanceof Integer || raw instanceof Long)) {
            throw DomainException.unauthorized("Invalid JWT " + name + " claim");
        }
        long val = ((Number) raw).longValue();
        if (requireNonNegative && val < 0L) {
            throw DomainException.unauthorized("Invalid JWT " + name + " claim");
        }
        return val;
    }

    private byte[] sign(String signingInput) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(HMAC_ALG);
        mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
        return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
    }
}
