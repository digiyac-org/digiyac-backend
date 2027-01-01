package com.digiyac.core.geo;

import java.time.Instant;

/**
 * Ephemeral latest GPS telemetry ping for an active courier.
 */
public record CourierTelemetry(
        double lat,
        double lng,
        Double headingDegrees,
        Double speedMps,
        String transportMode,
        Instant updatedAt
) {
}
