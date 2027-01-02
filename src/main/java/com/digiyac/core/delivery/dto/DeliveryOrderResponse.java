package com.digiyac.core.delivery.dto;

import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;

import java.time.Instant;
import java.util.UUID;

public record DeliveryOrderResponse(
        UUID id,
        String trackingCode,
        UUID universityId,
        UUID requesterId,
        UUID runnerId,
        FulfillmentMode fulfillmentMode,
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
        long deliveryFeeMinor,
        OrderStatus status,
        String pickupPhotoUrl,
        Instant arrivedDropoffAt,
        Instant deliveredAt,
        Instant createdAt,
        boolean prohibitedItemsConfirmed,
        Instant prohibitedItemsConfirmedAt
) {
    public DeliveryOrderResponse(
            UUID id,
            String trackingCode,
            UUID universityId,
            UUID requesterId,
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
            long deliveryFeeMinor,
            OrderStatus status,
            String pickupPhotoUrl,
            Instant arrivedDropoffAt,
            Instant deliveredAt,
            Instant createdAt,
            boolean prohibitedItemsConfirmed,
            Instant prohibitedItemsConfirmedAt
    ) {
        this(
                id,
                trackingCode,
                universityId,
                requesterId,
                runnerId,
                FulfillmentMode.ON_DEMAND,
                pickupLabel,
                dropoffLabel,
                pickupLat,
                pickupLng,
                dropoffLat,
                dropoffLng,
                receiverName,
                packageDescription,
                paymentMode,
                currency,
                deliveryFeeMinor,
                status,
                pickupPhotoUrl,
                arrivedDropoffAt,
                deliveredAt,
                createdAt,
                prohibitedItemsConfirmed,
                prohibitedItemsConfirmedAt
        );
    }

    public static DeliveryOrderResponse from(DeliveryOrderEntity e) {
        return new DeliveryOrderResponse(
                e.getId(),
                e.getTrackingCode(),
                e.getUniversityId(),
                e.getRequesterId(),
                e.getRunnerId(),
                e.getFulfillmentMode(),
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
                e.getDeliveryFeeMinor(),
                e.getStatus(),
                e.getPickupPhotoUrl(),
                e.getArrivedDropoffAt(),
                e.getDeliveredAt(),
                e.getCreatedAt(),
                e.isProhibitedItemsConfirmed(),
                e.getProhibitedItemsConfirmedAt()
        );
    }
}
