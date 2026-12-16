package com.digiyac.core.campus.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.math.BigDecimal;

public record UpdateUniversityPricingRequest(
        @Min(100) @Max(500_000) Long baseFeeMinor,
        @Min(0) @Max(5000) Integer commissionBps,
        @Min(0) @Max(5_000_000) Long debtLimitMinor,
        @DecimalMin("0.50") @DecimalMax("5.00") BigDecimal surgeMultiplier,
        Boolean active
) {
}
