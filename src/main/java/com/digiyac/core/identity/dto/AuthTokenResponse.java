package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.UserSummary;

public record AuthTokenResponse(
        String accessToken,
        long expiresInSeconds,
        UserSummary user
) {
}
