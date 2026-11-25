package com.digiyac.core.delivery;

import java.time.Instant;

/**
 * Public-safe tracking payload for WhatsApp quick-checkout links ({@code /d/:code}).
 */
public record PublicTrackingResponse(
        String trackingCode,
        OrderStatus status,
        PaymentMode paymentMode,
        String pickupLabel,
        String dropoffLabel,
        double pickupLat,
        double pickupLng,
        double dropoffLat,
        double dropoffLng,
        String currency,
        long deliveryFeeMinor,
        Instant waitingTimerStartedAt,
        Instant deliveredAt
) {
    static PublicTrackingResponse from(DeliveryOrderEntity e) {
        return new PublicTrackingResponse(
                e.getTrackingCode(),
                e.getStatus(),
                e.getPaymentMode(),
                e.getPickupLabel(),
                e.getDropoffLabel(),
                e.getPickupLat(),
                e.getPickupLng(),
                e.getDropoffLat(),
                e.getDropoffLng(),
                e.getCurrency(),
                e.getDeliveryFeeMinor(),
                e.getArrivedDropoffAt(),
                e.getDeliveredAt()
        );
    }
}
