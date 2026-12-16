package com.digiyac.core.campus.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateLandmarkRequest(
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Size(max = 60) String zoneCode,
        @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
        @DecimalMin("-180.0") @DecimalMax("180.0") double lng
) {
}
