package com.digiyac.core.campus.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateUniversityRequest(
        @NotBlank @Size(max = 160) String name,
        @NotBlank @Size(max = 80) @Pattern(regexp = "^[a-z0-9-]+$", message = "Slug must be lowercase alphanumeric with hyphens") String slug,
        @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter ISO code") String currency,
        @Min(100) @Max(500_000) Long baseFeeMinor,
        @Min(0) @Max(5000) Integer commissionBps,
        @Min(0) @Max(5_000_000) Long debtLimitMinor,
        @DecimalMin("0.50") @DecimalMax("5.00") BigDecimal surgeMultiplier
) {
}
