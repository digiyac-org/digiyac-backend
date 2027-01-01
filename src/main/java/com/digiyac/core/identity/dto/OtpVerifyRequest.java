package com.digiyac.core.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.UUID;

public record OtpVerifyRequest(
        @NotNull UUID challengeId,
        @NotBlank @Pattern(regexp = "^\\d{4}$", message = "must be a 4-digit code") String code
) {
    @Override
    public String toString() {
        return "OtpVerifyRequest[challengeId=" + challengeId + ", code=****]";
    }
}
