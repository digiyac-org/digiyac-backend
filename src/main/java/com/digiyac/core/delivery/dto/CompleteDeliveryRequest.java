package com.digiyac.core.delivery.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record CompleteDeliveryRequest(
        @NotBlank @Pattern(regexp = "\\d{4}", message = "deliveryOtp must be 4 digits") String deliveryOtp
) {
}
