package com.digiyac.core.delivery.dto;

import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;

import java.time.Instant;

/**
 * Public-safe tracking payload for shareable drop-off pin links ({@code /d/:code}).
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
        Instant deliveredAt,
        LiveCourierLocationView liveCourier
) {
    public static PublicTrackingResponse from(DeliveryOrderEntity e) {
        return from(e, null);
    }

    public static PublicTrackingResponse from(DeliveryOrderEntity e, LiveCourierLocationView liveCourier) {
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
                e.getDeliveredAt(),
                liveCourier
        );
    }
}
