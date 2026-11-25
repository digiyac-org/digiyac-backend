package com.digiyac.core.identity.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record GuestCheckoutRequest(
        @NotBlank String fullName,
        @NotBlank String phone,
        UUID universityId
) {
}
