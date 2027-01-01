package com.digiyac.core.dispatch.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record RunnerPresenceRequest(
        @NotNull UUID universityId,
        @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng,
        @DecimalMin("0.0") @DecimalMax("360.0") Double headingDegrees,
        @DecimalMin("0.0") @DecimalMax("60.0") Double speedMps
) {
    @JsonCreator
    public RunnerPresenceRequest {
    }

    @JsonIgnore
    public RunnerPresenceRequest(UUID universityId, double lat, double lng) {
        this(universityId, Double.valueOf(lat), Double.valueOf(lng), null, null);
    }
}
