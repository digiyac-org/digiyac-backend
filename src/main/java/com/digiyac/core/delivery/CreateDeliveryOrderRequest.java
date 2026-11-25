package com.digiyac.core.delivery;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateDeliveryOrderRequest(
        @NotNull UUID universityId,
        UUID sellerId,
        UUID pickupLandmarkId,
        UUID dropoffLandmarkId,
        @NotBlank String pickupLabel,
        @NotBlank String dropoffLabel,
        double pickupLat,
        double pickupLng,
        double dropoffLat,
        double dropoffLng,
        @NotBlank String receiverName,
        @NotBlank String receiverPhone,
        @NotBlank String packageDescription,
        @NotNull PaymentMode paymentMode,
        @Min(0) long itemAmountMinor
) {
}
