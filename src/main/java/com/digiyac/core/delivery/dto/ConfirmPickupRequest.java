package com.digiyac.core.delivery.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ConfirmPickupRequest(
        @NotBlank String pickupPhotoUrl,
        @NotBlank @Pattern(regexp = "\\d{4}", message = "pickupCode must be 4 digits") String pickupCode
) {
}
