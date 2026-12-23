package com.digiyac.core.delivery.port;

import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;

import java.util.UUID;

/**
 * Read-only view of a {@code SEARCHING_RUNNER} delivery order exposed by {@code delivery} to {@code dispatch}.
 */
public record OpenDispatchOrderView(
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
    public OrderReadyForDispatchEvent toDispatchEvent() {
        return new OrderReadyForDispatchEvent(
                orderId,
                trackingCode,
                universityId,
                requesterId,
                pickupLabel,
                dropoffLabel,
                packageDescription,
                pickupLat,
                pickupLng,
                routeDistanceMeters,
                paymentMode,
                deliveryFeeMinor
        );
    }
}
