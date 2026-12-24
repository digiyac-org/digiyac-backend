package com.digiyac.core.delivery.event;

import com.digiyac.core.delivery.PaymentMode;

import java.util.UUID;

public record OrderReadyForDispatchEvent(
        UUID orderId,
        String trackingCode,
        UUID universityId,
        UUID requesterId,
        String pickupLabel,
        String dropoffLabel,
        String packageDescription,
        double pickupLat,
        double pickupLng,
        double routeDistanceMeters,
        PaymentMode paymentMode,
        long deliveryFeeMinor
) {
}
