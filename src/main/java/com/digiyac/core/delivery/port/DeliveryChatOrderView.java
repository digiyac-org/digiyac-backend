package com.digiyac.core.delivery.port;

import com.digiyac.core.delivery.OrderStatus;

import java.util.UUID;

/**
 * Read-only view of a delivery order exposed by {@code delivery} to {@code comms} for chat authorization.
 */
public record DeliveryChatOrderView(
        UUID orderId,
        String trackingCode,
        UUID requesterId,
        UUID runnerId,
        OrderStatus status
) {
}
