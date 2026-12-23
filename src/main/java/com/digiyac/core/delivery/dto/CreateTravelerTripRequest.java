package com.digiyac.core.delivery.dto;

import com.digiyac.core.delivery.ParcelSize;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public record CreateTravelerTripRequest(
        @NotNull UUID universityId,
        @NotBlank @Size(max = 80) String originCity,
        @NotBlank @Size(max = 80) String destinationCity,
        @NotBlank @Size(max = 160) String meetingPoint,
        @NotBlank @Size(max = 160) String dropoffPoint,
        @NotNull Instant departureAt,
        @NotNull ParcelSize maxParcelSize,
        @Min(1) @Max(5) int totalSlots,
        @Min(100) @Max(500_000) long askingFeeMinor,
        @Size(max = 140) String transportNote
) {
}
