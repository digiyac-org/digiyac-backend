package com.digiyac.core.dispatch.dto;

import com.digiyac.core.delivery.OrderStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Real-time STOMP live tracking update broadcast to {@code /topic/orders/{orderId}/tracking}
 * and {@code /user/{requesterId}/queue/tracking}.
 * Privacy invariant: never includes courier ID, phone number, or personal identity;
 * terminal transitions emit {@code null} coordinates so client maps clear the courier pin immediately.
 */
public record OrderTrackingUpdateResponse(
        UUID orderId,
        String trackingCode,
        OrderStatus status,
        Double lat,
        Double lng,
        Double headingDegrees,
        Double speedMps,
        Long distanceRemainingMeters,
        Integer etaMinutes,
        Instant estimatedArrivalAt,
        String leg,
        Instant updatedAt
) {
    public static OrderTrackingUpdateResponse cleared(
            UUID orderId,
            String trackingCode,
            OrderStatus status,
            Instant updatedAt
    ) {
        return new OrderTrackingUpdateResponse(
                orderId,
                trackingCode,
                status,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                updatedAt
        );
    }
}
