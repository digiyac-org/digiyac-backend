package com.digiyac.core.delivery;

import java.util.UUID;

/**
 * Port implemented by {@code campus} to compute dynamic zone/surge delivery fees.
 */
public interface DeliveryPricingPort {

    FeeQuote quote(UUID universityId, double pickupLat, double pickupLng, double dropoffLat, double dropoffLng);
}
