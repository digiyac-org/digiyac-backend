package com.digiyac.core.delivery;

import java.util.UUID;

public record OrderDisputedEvent(
        UUID orderId,
        String trackingCode,
        UUID raisedByUserId,
        String reason
) {
}
