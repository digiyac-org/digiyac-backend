package com.digiyac.core.delivery.service;

import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.FeeQuote;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnMissingBean(DeliveryPricingPort.class)
public class DefaultDeliveryPricingAdapter implements DeliveryPricingPort {

    private static final long BASE_FEE_MINOR = 50_000L;
    private static final long PER_KM_AFTER_500M_MINOR = 15_000L;
    private static final int DEFAULT_COMMISSION_BPS = 2000;

    @Override
    public FeeQuote quote(UUID universityId, double pickupLat, double pickupLng, double dropoffLat, double dropoffLng) {
        double meters = GeoDistance.distanceMeters(pickupLat, pickupLng, dropoffLat, dropoffLng);
        long extraKm = meters > 500.0 ? Math.round(Math.ceil((meters - 500.0) / 1000.0)) : 0L;
        long totalFee = BASE_FEE_MINOR + (extraKm * PER_KM_AFTER_500M_MINOR);
        return new FeeQuote(Money.ofMinor(totalFee, "NGN"), DEFAULT_COMMISSION_BPS);
    }
}
