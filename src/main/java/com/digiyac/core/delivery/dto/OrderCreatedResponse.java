package com.digiyac.core.delivery.dto;

/**
 * Returned only on initial creation so sender &amp; recipient receive their one-time 4-digit codes.
 */
public record OrderCreatedResponse(
        DeliveryOrderResponse order,
        String pickupCode,
        String deliveryOtp
) {
}
