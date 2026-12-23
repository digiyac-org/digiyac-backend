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
 * Primary {@link DeliveryPricingPort} backed by per-university pricing, tapered metro distance tiers (ADR-0001),
 * and live surge multipliers in PostgreSQL.
 */
@Primary
@Component
public class CampusPricingAdapter implements DeliveryPricingPort {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;
    private static final long FALLBACK_BASE_FEE_MINOR = 500L;
    private static final double TIER1_LIMIT_METERS = 1_000.0;
    private static final double TIER2_LIMIT_METERS = 5_000.0;
    private static final double TIER3_LIMIT_METERS = 20_000.0;
    private static final long TIER1_FEE_PER_100M_MINOR = 50L;
    private static final long TIER2_FEE_PER_KM_MINOR = 250L;
    private static final long TIER3_FEE_PER_KM_MINOR = 150L;
    private static final long TIER4_FEE_PER_KM_MINOR = 100L;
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
        long subtotalMinor = calculateTaperedSubtotalMinor(baseFeeMinor, meters);
        long totalFeeMinor = BigDecimal.valueOf(subtotalMinor)
                .multiply(surgeMultiplier)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();

        return new FeeQuote(Money.ofMinor(totalFeeMinor, currency), commissionBps);
    }

    public static long calculateTaperedSubtotalMinor(long baseFeeMinor, double meters) {
        if (meters <= 0.0) {
            return baseFeeMinor;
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

        return baseFeeMinor + tier1Fee + tier2Fee + tier3Fee + tier4Fee;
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
