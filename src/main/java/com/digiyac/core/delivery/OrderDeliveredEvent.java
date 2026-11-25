package com.digiyac.core.delivery;

import java.util.UUID;

public record OrderDeliveredEvent(
        UUID orderId,
        String trackingCode,
        UUID runnerId,
        PaymentMode paymentMode
) {
}
