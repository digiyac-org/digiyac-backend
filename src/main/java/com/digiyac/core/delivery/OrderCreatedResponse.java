package com.digiyac.core.delivery;

/**
 * Returned only on initial creation so sender &amp; receiver receive their one-time 4-digit codes.
 */
public record OrderCreatedResponse(
        DeliveryOrderResponse order,
        String pickupCode,
        String deliveryOtp
) {
}
