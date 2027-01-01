package com.digiyac.core.delivery.dto;

import java.time.Instant;

/**
 * Privacy-safe live courier location and dynamic ETA payload attached to {@link PublicTrackingResponse}
 * strictly while a delivery is actively in progress ({@code ASSIGNED}, {@code ARRIVED_PICKUP}, or {@code IN_TRANSIT}).
 * Never exposes courier ID, phone, or personal identity.
 */
public record LiveCourierLocationView(
        double lat,
        double lng,
        Double headingDegrees,
        Double speedMps,
        long distanceRemainingMeters,
        int etaMinutes,
        Instant estimatedArrivalAt,
        String leg,
        Instant updatedAt
) {
}
