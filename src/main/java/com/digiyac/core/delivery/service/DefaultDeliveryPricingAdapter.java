package com.digiyac.core.delivery.service;

import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.FeeQuote;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class DefaultDeliveryPricingAdapter implements DeliveryPricingPort {

    public static final long BASE_FEE_MINOR = 500L;
    public static final double DISTANCE_STEP_METERS = 100.0;
    public static final long FEE_PER_STEP_MINOR = 100L;
    private static final int DEFAULT_COMMISSION_BPS = 2000;

    @Override
    public FeeQuote quote(UUID universityId, double pickupLat, double pickupLng, double dropoffLat, double dropoffLng) {
        double meters = GeoDistance.distanceMeters(pickupLat, pickupLng, dropoffLat, dropoffLng);
        long distanceSteps = meters > 0.0 ? Math.round(Math.ceil(meters / DISTANCE_STEP_METERS)) : 0L;
        long totalFee = BASE_FEE_MINOR + (distanceSteps * FEE_PER_STEP_MINOR);
        return new FeeQuote(Money.ofMinor(totalFee, "GHS"), DEFAULT_COMMISSION_BPS);
    }
}
