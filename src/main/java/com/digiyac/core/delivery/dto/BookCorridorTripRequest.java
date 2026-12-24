package com.digiyac.core.delivery.dto;

import com.digiyac.core.delivery.ParcelSize;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record BookCorridorTripRequest(
        @NotBlank @Size(max = 140) String receiverName,
        @NotBlank @Size(max = 32) String receiverPhone,
        @NotBlank @Size(max = 280) String packageDescription,
        @NotNull ParcelSize parcelSize,
        @AssertTrue(message = "You must confirm the parcel contains no prohibited items and can be inspected at handoff")
        boolean prohibitedItemsConfirmed
) {
}
