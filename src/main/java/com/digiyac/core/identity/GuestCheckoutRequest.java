package com.digiyac.core.identity;

import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record GuestCheckoutRequest(
        @NotBlank String fullName,
        @NotBlank String phone,
        UUID universityId
) {
}
