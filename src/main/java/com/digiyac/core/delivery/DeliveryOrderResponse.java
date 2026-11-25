package com.digiyac.core.delivery;

import java.time.Instant;
import java.util.UUID;

public record DeliveryOrderResponse(
        UUID id,
        String trackingCode,
        UUID universityId,
        UUID requesterId,
        UUID sellerId,
        UUID runnerId,
        String pickupLabel,
        String dropoffLabel,
        double pickupLat,
        double pickupLng,
        double dropoffLat,
        double dropoffLng,
        String receiverName,
        String packageDescription,
        PaymentMode paymentMode,
        String currency,
        long itemAmountMinor,
        long deliveryFeeMinor,
        OrderStatus status,
        String pickupPhotoUrl,
        Instant arrivedDropoffAt,
        Instant deliveredAt,
        Instant createdAt
) {
    static DeliveryOrderResponse from(DeliveryOrderEntity e) {
        return new DeliveryOrderResponse(
                e.getId(),
                e.getTrackingCode(),
                e.getUniversityId(),
                e.getRequesterId(),
                e.getSellerId(),
                e.getRunnerId(),
                e.getPickupLabel(),
                e.getDropoffLabel(),
                e.getPickupLat(),
                e.getPickupLng(),
                e.getDropoffLat(),
                e.getDropoffLng(),
                e.getReceiverName(),
                e.getPackageDescription(),
                e.getPaymentMode(),
                e.getCurrency(),
                e.getItemAmountMinor(),
                e.getDeliveryFeeMinor(),
                e.getStatus(),
                e.getPickupPhotoUrl(),
                e.getArrivedDropoffAt(),
                e.getDeliveredAt(),
                e.getCreatedAt()
        );
    }
}
