package com.digiyac.core.delivery;

import java.util.UUID;

public record OrderAssignedEvent(
        UUID orderId,
        String trackingCode,
        UUID runnerId
) {
}
