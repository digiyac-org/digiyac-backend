package com.digiyac.core.campus.service;

import com.digiyac.core.campus.entity.UniversityEntity;
import com.digiyac.core.campus.repository.UniversityRepository;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.FeeQuote;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Primary {@link DeliveryPricingPort} backed by per-university pricing and surge multipliers in PostgreSQL.
 */
@Primary
@Component
public class CampusPricingAdapter implements DeliveryPricingPort {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;
    private static final long FALLBACK_BASE_FEE_MINOR = 500L;
    private static final double DISTANCE_STEP_METERS = 100.0;
    private static final long FEE_PER_STEP_MINOR = 100L;
    private static final int FALLBACK_COMMISSION_BPS = 2000;
    private static final String FALLBACK_CURRENCY = "GHS";

    private final UniversityRepository universityRepository;

    public CampusPricingAdapter(UniversityRepository universityRepository) {
        this.universityRepository = universityRepository;
    }

    @Override
    public FeeQuote quote(UUID universityId, double pickupLat, double pickupLng, double dropoffLat, double dropoffLng) {
        UniversityEntity university = universityId != null
                ? universityRepository.findById(universityId).orElse(null)
                : null;

        long baseFeeMinor = university != null ? university.getBaseFeeMinor() : FALLBACK_BASE_FEE_MINOR;
        int commissionBps = university != null ? university.getCommissionBps() : FALLBACK_COMMISSION_BPS;
        String currency = university != null ? university.getCurrency() : FALLBACK_CURRENCY;
        BigDecimal surgeMultiplier = university != null && university.getSurgeMultiplier() != null
                ? university.getSurgeMultiplier()
                : BigDecimal.ONE;

        double meters = haversineMeters(pickupLat, pickupLng, dropoffLat, dropoffLng);
        long distanceSteps = meters > 0.0 ? Math.round(Math.ceil(meters / DISTANCE_STEP_METERS)) : 0L;
        long subtotalMinor = baseFeeMinor + (distanceSteps * FEE_PER_STEP_MINOR);
        long totalFeeMinor = BigDecimal.valueOf(subtotalMinor)
                .multiply(surgeMultiplier)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();

        return new FeeQuote(Money.ofMinor(totalFeeMinor, currency), commissionBps);
    }

    private static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2.0);
        double sinLng = Math.sin(dLng / 2.0);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        return EARTH_RADIUS_METERS * c;
    }
}
