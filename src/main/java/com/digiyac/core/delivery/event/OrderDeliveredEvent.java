package com.digiyac.core.delivery.event;

import com.digiyac.core.delivery.PaymentMode;

import java.util.UUID;

public record OrderDeliveredEvent(
        UUID orderId,
        String trackingCode,
        UUID runnerId,
        PaymentMode paymentMode
) {
}
