package com.digiyac.core.dispatch.dto;

import com.digiyac.core.dispatch.CourierAvailability;
import java.time.Instant;

public record CourierAvailabilityResponse(
        CourierAvailability status,
        Instant heartbeatExpiresAt,
        boolean locationActive
) {
}
