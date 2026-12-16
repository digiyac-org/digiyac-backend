package com.digiyac.core.dispatch.dto;

import com.digiyac.core.dispatch.CourierAvailability;
import jakarta.validation.constraints.NotNull;

public record AvailabilityRequest(@NotNull CourierAvailability status) {
}
