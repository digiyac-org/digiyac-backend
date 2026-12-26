package com.digiyac.core.delivery.dto;

import com.digiyac.core.delivery.PaymentMode;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateDeliveryOrderRequest(
        @NotNull UUID universityId,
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
        @AssertTrue(message = "You must confirm the parcel contains no prohibited items under Ghanaian law")
        boolean prohibitedItemsConfirmed
) {
}
