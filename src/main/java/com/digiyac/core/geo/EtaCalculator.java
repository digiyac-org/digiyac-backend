package com.digiyac.core.geo;

import java.time.Instant;

/**
 * Pure domain ETA & remaining-distance calculator for live courier telemetry.
 * Applies a 1.28x urban street-winding factor over straight-line Haversine distance
 * and blends measured GPS speed with realistic Ghana transport-mode baselines.
 */
public final class EtaCalculator {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;
    private static final double ROAD_WINDING_FACTOR = 1.28;
    private static final double ARRIVING_THRESHOLD_METERS = 40.0;
    private static final double MIN_MOVING_SPEED_MPS = 0.6;
    private static final int MAX_ETA_MINUTES = 360;

    private EtaCalculator() {
    }

    public record EtaEstimate(
            long distanceRemainingMeters,
            int etaMinutes,
            Instant estimatedArrivalAt,
            String leg
    ) {
    }

    public static EtaEstimate estimate(
            double courierLat,
            double courierLng,
            double targetLat,
            double targetLng,
            String transportMode,
            Double measuredSpeedMps,
            String leg,
            Instant now
    ) {
        double straightMeters = haversineMeters(courierLat, courierLng, targetLat, targetLng);
        long distanceRemainingMeters = Math.max(0L, Math.round(straightMeters));
        if (distanceRemainingMeters <= ARRIVING_THRESHOLD_METERS) {
            return new EtaEstimate(distanceRemainingMeters, 0, now, leg);
        }

        double baselineSpeed = baselineSpeedMps(transportMode);
        double effectiveSpeed = baselineSpeed;
        if (measuredSpeedMps != null && Double.isFinite(measuredSpeedMps) && measuredSpeedMps >= MIN_MOVING_SPEED_MPS) {
            double clampedMeasured = Math.min(measuredSpeedMps, maxSpeedForMode(transportMode));
            effectiveSpeed = (baselineSpeed * 0.45) + (clampedMeasured * 0.55);
        }

        double roadMeters = straightMeters * ROAD_WINDING_FACTOR;
        int etaMinutes = (int) Math.ceil((roadMeters / effectiveSpeed) / 60.0);
        int boundedMinutes = Math.max(1, Math.min(MAX_ETA_MINUTES, etaMinutes));
        return new EtaEstimate(
                distanceRemainingMeters,
                boundedMinutes,
                now.plusSeconds(boundedMinutes * 60L),
                leg
        );
    }

    public static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2.0);
        double sinLng = Math.sin(dLng / 2.0);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        return EARTH_RADIUS_METERS * c;
    }

    public static void validateFiniteCoordinates(double lat, double lng) {
        if (!Double.isFinite(lat) || lat < -90.0 || lat > 90.0) {
            throw new IllegalArgumentException("Latitude must be between -90 and 90");
        }
        if (!Double.isFinite(lng) || lng < -180.0 || lng > 180.0) {
            throw new IllegalArgumentException("Longitude must be between -180 and 180");
        }
    }

    public static Double normalizeHeading(Double headingDegrees) {
        if (headingDegrees == null || !Double.isFinite(headingDegrees)) {
            return null;
        }
        double normalized = ((headingDegrees % 360.0) + 360.0) % 360.0;
        return Math.round(normalized * 10.0) / 10.0;
    }

    public static Double normalizeSpeed(Double speedMps) {
        if (speedMps == null || !Double.isFinite(speedMps) || speedMps < 0.0) {
            return null;
        }
        double clamped = Math.min(60.0, speedMps);
        return Math.round(clamped * 100.0) / 100.0;
    }

    private static double baselineSpeedMps(String transportMode) {
        if (transportMode == null) {
            return 4.5;
        }
        return switch (transportMode.toUpperCase()) {
            case "FOOT" -> 1.35;
            case "BICYCLE" -> 4.0;
            case "SCOOTER" -> 7.5;
            case "BIKE" -> 9.0;
            default -> 4.5;
        };
    }

    private static double maxSpeedForMode(String transportMode) {
        if (transportMode == null) {
            return 18.0;
        }
        return switch (transportMode.toUpperCase()) {
            case "FOOT" -> 3.0;
            case "BICYCLE" -> 8.5;
            case "SCOOTER" -> 15.0;
            case "BIKE" -> 22.0;
            default -> 18.0;
        };
    }
}
