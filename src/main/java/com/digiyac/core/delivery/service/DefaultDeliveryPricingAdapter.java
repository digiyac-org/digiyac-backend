package com.digiyac.core.delivery.service;

import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.FeeQuote;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class DefaultDeliveryPricingAdapter implements DeliveryPricingPort {

    public static final long BASE_FEE_MINOR = 500L;
    private static final double TIER1_LIMIT_METERS = 1_000.0;
    private static final double TIER2_LIMIT_METERS = 5_000.0;
    private static final double TIER3_LIMIT_METERS = 20_000.0;
    private static final long TIER1_FEE_PER_100M_MINOR = 50L;
    private static final long TIER2_FEE_PER_KM_MINOR = 250L;
    private static final long TIER3_FEE_PER_KM_MINOR = 150L;
    private static final long TIER4_FEE_PER_KM_MINOR = 100L;
    private static final int DEFAULT_COMMISSION_BPS = 2000;

    @Override
    public FeeQuote quote(UUID universityId, double pickupLat, double pickupLng, double dropoffLat, double dropoffLng) {
        double meters = GeoDistance.distanceMeters(pickupLat, pickupLng, dropoffLat, dropoffLng);
        long totalFee = calculateTaperedFeeMinor(meters);
        return new FeeQuote(Money.ofMinor(totalFee, "GHS"), DEFAULT_COMMISSION_BPS);
    }

    public static long calculateTaperedFeeMinor(double meters) {
        if (meters <= 0.0) {
            return BASE_FEE_MINOR;
        }
        double tier1Meters = Math.min(meters, TIER1_LIMIT_METERS);
        long tier1Fee = Math.round(Math.ceil(tier1Meters / 100.0)) * TIER1_FEE_PER_100M_MINOR;

        double tier2Meters = Math.max(0.0, Math.min(meters, TIER2_LIMIT_METERS) - TIER1_LIMIT_METERS);
        long tier2Fee = tier2Meters > 0.0
                ? Math.round(Math.ceil(tier2Meters / 1_000.0)) * TIER2_FEE_PER_KM_MINOR
                : 0L;

        double tier3Meters = Math.max(0.0, Math.min(meters, TIER3_LIMIT_METERS) - TIER2_LIMIT_METERS);
        long tier3Fee = tier3Meters > 0.0
                ? Math.round(Math.ceil(tier3Meters / 1_000.0)) * TIER3_FEE_PER_KM_MINOR
                : 0L;

        double tier4Meters = Math.max(0.0, meters - TIER3_LIMIT_METERS);
        long tier4Fee = tier4Meters > 0.0
                ? Math.round(Math.ceil(tier4Meters / 1_000.0)) * TIER4_FEE_PER_KM_MINOR
                : 0L;

        return BASE_FEE_MINOR + tier1Fee + tier2Fee + tier3Fee + tier4Fee;
    }
}
