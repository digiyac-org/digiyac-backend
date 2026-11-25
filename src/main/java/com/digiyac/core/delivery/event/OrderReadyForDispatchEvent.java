package com.digiyac.core.delivery.event;

import com.digiyac.core.delivery.PaymentMode;

import java.util.UUID;

public record OrderReadyForDispatchEvent(
        UUID orderId,
        UUID universityId,
        double pickupLat,
        double pickupLng,
        PaymentMode paymentMode,
        long deliveryFeeMinor
) {
}
