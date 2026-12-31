package com.digiyac.core.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PasswordResetRequest(
        @NotBlank(message = "Email or phone number is required")
        @Size(max = 160, message = "Identifier is too long")
        String identifier
) {
}
