package com.digiyac.core.delivery.event;

import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Published by {@code delivery} when an assigned {@code ON_DEMAND} order transitions
 * between live-tracking or terminal states so {@code dispatch} can push immediate
 * {@code AFTER_COMMIT} STOMP updates without performing a post-commit DB read.
 */
public record OrderTrackingStateChangedEvent(
        UUID orderId,
        String trackingCode,
        UUID requesterId,
        UUID runnerId,
        FulfillmentMode fulfillmentMode,
        OrderStatus status,
        double pickupLat,
        double pickupLng,
        double dropoffLat,
        double dropoffLng,
        Instant arrivedDropoffAt,
        long version
) {
    public boolean isTerminal() {
        return status == OrderStatus.DELIVERED
                || status == OrderStatus.CANCELLED
                || status == OrderStatus.REFUNDED
                || status == OrderStatus.DISPUTED;
    }
}
