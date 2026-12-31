package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.UserSummary;

public record AuthTokenResponse(
        String accessToken,
        long expiresInSeconds,
        String refreshToken,
        long refreshExpiresInSeconds,
        UserSummary user
) {
    public AuthTokenResponse(String accessToken, long expiresInSeconds, UserSummary user) {
        this(accessToken, expiresInSeconds, null, 0L, user);
    }
}
