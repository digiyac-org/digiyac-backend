package com.digiyac.core.delivery.port;

import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.geo.CourierTelemetry;
import com.digiyac.core.geo.EtaCalculator;

import java.time.Instant;
import java.util.UUID;

/**
 * Read-only active delivery projection exposed by {@code delivery} to {@code dispatch}
 * so courier GPS heartbeats can broadcast live ETA and coordinates to participants.
 */
public record ActiveRunnerOrderView(
        UUID orderId,
        String trackingCode,
        UUID requesterId,
        UUID runnerId,
        FulfillmentMode fulfillmentMode,
        OrderStatus status,
        double pickupLat,
        double pickupLng,
        double dropoffLat,
        double dropoffLng,
        Instant arrivedDropoffAt
) {

    private static final double AT_DROPOFF_MAX_DRIFT_METERS = 150.0;

    /**
     * Live courier GPS tracking is strictly limited to active {@code ON_DEMAND} orders
     * with an assigned runner. {@code CORRIDOR_TRIP} inter-city bookings and terminal/unassigned
     * orders never expose live GPS coordinates.
     */
    public boolean isLiveTrackingActive() {
        return fulfillmentMode == FulfillmentMode.ON_DEMAND
                && runnerId != null
                && (status == OrderStatus.ASSIGNED
                        || status == OrderStatus.ARRIVED_PICKUP
                        || status == OrderStatus.IN_TRANSIT);
    }

    /**
     * Computes remaining distance and dynamic ETA for the order's active fulfillment leg.
     */
    public EtaCalculator.EtaEstimate estimateEta(CourierTelemetry telemetry, Instant now) {
        if (status == OrderStatus.ASSIGNED) {
            return EtaCalculator.estimate(
                    telemetry.lat(),
                    telemetry.lng(),
                    pickupLat,
                    pickupLng,
                    telemetry.transportMode(),
                    telemetry.speedMps(),
                    "TO_PICKUP",
                    now
            );
        }
        if (status == OrderStatus.ARRIVED_PICKUP) {
            return EtaCalculator.estimate(
                    pickupLat,
                    pickupLng,
                    dropoffLat,
                    dropoffLng,
                    telemetry.transportMode(),
                    null,
                    "AT_PICKUP",
                    now
            );
        }
        if (status == OrderStatus.IN_TRANSIT && arrivedDropoffAt != null) {
            double distMeters = EtaCalculator.haversineMeters(
                    telemetry.lat(), telemetry.lng(), dropoffLat, dropoffLng);
            if (distMeters <= AT_DROPOFF_MAX_DRIFT_METERS) {
                return new EtaCalculator.EtaEstimate(Math.max(0L, Math.round(distMeters)), 0, now, "AT_DROPOFF");
            }
        }
        return EtaCalculator.estimate(
                telemetry.lat(),
                telemetry.lng(),
                dropoffLat,
                dropoffLng,
                telemetry.transportMode(),
                telemetry.speedMps(),
                "TO_DROPOFF",
                now
        );
    }
}
