package com.digiyac.core.dispatch.dto;

import com.digiyac.core.delivery.PaymentMode;

import java.time.Instant;
import java.util.UUID;

public record DispatchOfferResponse(
        UUID offerId,
        UUID orderId,
        UUID universityId,
        UUID runnerId,
        double pickupLat,
        double pickupLng,
        PaymentMode paymentMode,
        long deliveryFeeMinor,
        double distanceMeters,
        Instant expiresAt
) {
}
