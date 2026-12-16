package com.digiyac.core.dispatch.dto;

import com.digiyac.core.delivery.PaymentMode;

import java.time.Instant;
import java.util.UUID;

public record DispatchOfferResponse(
        UUID offerId,
        UUID orderId,
        String trackingCode,
        UUID universityId,
        UUID runnerId,
        String pickupLabel,
        String dropoffLabel,
        String packageDescription,
        double pickupLat,
        double pickupLng,
        PaymentMode paymentMode,
        long deliveryFeeMinor,
        double distanceMeters,
        Instant expiresAt
) {
}
