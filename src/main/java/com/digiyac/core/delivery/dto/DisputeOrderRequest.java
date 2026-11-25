package com.digiyac.core.delivery.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DisputeOrderRequest(
        @NotBlank @Size(max = 280) String reason
) {
}
