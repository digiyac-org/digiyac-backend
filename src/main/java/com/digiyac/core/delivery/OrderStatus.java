package com.digiyac.core.delivery;

public enum OrderStatus {
    AWAITING_PAYMENT,
    SEARCHING_RUNNER,
    ASSIGNED,
    ARRIVED_PICKUP,
    IN_TRANSIT,
    DELIVERED,
    DISPUTED,
    CANCELLED,
    REFUNDED
}
