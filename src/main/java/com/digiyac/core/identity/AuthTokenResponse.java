package com.digiyac.core.identity;

public record AuthTokenResponse(
        String accessToken,
        long expiresInSeconds,
        UserSummary user
) {
}
