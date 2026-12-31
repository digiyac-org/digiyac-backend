package com.digiyac.core.identity.dto;

import jakarta.validation.constraints.Size;

public record RefreshTokenRequest(
        @Size(max = 256, message = "Invalid refresh token")
        String refreshToken
) {
}
