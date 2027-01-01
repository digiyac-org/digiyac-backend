package com.digiyac.core.geo.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateGeoPlaceRequest(
        @NotBlank @Size(max = 160) String name,
        @Size(max = 500) String aliases,
        @Size(max = 48) String category,
        @Size(max = 120) String area,
        @NotBlank @Size(max = 80) String city,
        @NotBlank @Size(max = 80) String region,
        @Pattern(regexp = "^$|^[A-Za-z]{2}-\\d{3,4}-\\d{4}$", message = "Digital address must match GhanaPostGPS format (e.g. GA-183-8164)")
        String digitalAddress,
        @NotNull @DecimalMin("4.70") @DecimalMax("11.20") Double lat,
        @NotNull @DecimalMin("-3.30") @DecimalMax("1.25") Double lng,
        @Min(1) @Max(1000) Integer popularityScore
) {
}
