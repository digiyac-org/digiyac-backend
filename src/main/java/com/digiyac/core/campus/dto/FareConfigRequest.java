package com.digiyac.core.campus.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record FareConfigRequest(
        @NotBlank @Size(min = 3, max = 3) String currency,
        @PositiveOrZero long baseFeeMinor,
        @PositiveOrZero long includedDistanceMeters,
        @PositiveOrZero long additionalFeeMinor,
        @PositiveOrZero long minimumFeeMinor,
        @PositiveOrZero @Max(10_000) int commissionBps,
        @NotNull @DecimalMin("1.0000") BigDecimal surgeMultiplier
) {
}
