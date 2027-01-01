package com.digiyac.core.geo;

import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.port.ActiveRunnerOrderView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EtaCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    @Test
    void returnsZeroMinutesAtOrBelowArrivingThresholdAndPositiveAboveIt() {
        // ~15m apart -> 0 min
        EtaCalculator.EtaEstimate arriving = EtaCalculator.estimate(
                4.90750, -1.75550,
                4.90760, -1.75550,
                "BIKE",
                8.0,
                "TO_DROPOFF",
                NOW
        );
        assertThat(arriving.distanceRemainingMeters()).isLessThanOrEqualTo(40L);
        assertThat(arriving.etaMinutes()).isZero();
        assertThat(arriving.estimatedArrivalAt()).isEqualTo(NOW);
        assertThat(arriving.leg()).isEqualTo("TO_DROPOFF");

        // ~60m apart (> 40m threshold) -> >= 1 min
        EtaCalculator.EtaEstimate approaching = EtaCalculator.estimate(
                4.90750, -1.75550,
                4.90805, -1.75550,
                "BIKE",
                8.0,
                "TO_DROPOFF",
                NOW
        );
        assertThat(approaching.distanceRemainingMeters()).isGreaterThan(40L);
        assertThat(approaching.etaMinutes()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void scalesEtaByTransportModeBlendsMeasuredSpeedAndCapsMaxMinutes() {
        EtaCalculator.EtaEstimate foot = EtaCalculator.estimate(
                4.9075, -1.7555, 4.9250, -1.7690, "FOOT", null, "TO_DROPOFF", NOW);
        EtaCalculator.EtaEstimate bicycle = EtaCalculator.estimate(
                4.9075, -1.7555, 4.9250, -1.7690, "BICYCLE", null, "TO_DROPOFF", NOW);
        EtaCalculator.EtaEstimate bike = EtaCalculator.estimate(
                4.9075, -1.7555, 4.9250, -1.7690, "BIKE", null, "TO_DROPOFF", NOW);
        EtaCalculator.EtaEstimate fastBike = EtaCalculator.estimate(
                4.9075, -1.7555, 4.9250, -1.7690, "BIKE", 18.0, "TO_DROPOFF", NOW);

        assertThat(foot.etaMinutes()).isGreaterThan(bicycle.etaMinutes());
        assertThat(bicycle.etaMinutes()).isGreaterThan(bike.etaMinutes());
        assertThat(fastBike.etaMinutes()).isLessThanOrEqualTo(bike.etaMinutes());
        assertThat(bike.estimatedArrivalAt()).isEqualTo(NOW.plusSeconds(bike.etaMinutes() * 60L));

        // Extreme cross-country distance caps at MAX_ETA_MINUTES (360)
        EtaCalculator.EtaEstimate capped = EtaCalculator.estimate(
                4.9075, -1.7555, 9.4034, -0.8424, "FOOT", null, "TO_DROPOFF", NOW);
        assertThat(capped.etaMinutes()).isEqualTo(360);
    }

    @Test
    void activeRunnerOrderViewRoutesEachFulfillmentLegAndExcludesCorridorTrips() {
        CourierTelemetry nearPickup = new CourierTelemetry(4.9075, -1.7555, 90.0, 5.0, "BICYCLE", NOW);
        CourierTelemetry nearDropoff = new CourierTelemetry(4.9251, -1.7690, 90.0, 0.5, "BICYCLE", NOW);

        ActiveRunnerOrderView assigned = new ActiveRunnerOrderView(
                UUID.randomUUID(), "DGY-AAA111", UUID.randomUUID(), UUID.randomUUID(),
                FulfillmentMode.ON_DEMAND, OrderStatus.ASSIGNED, 4.9120, -1.7555, 4.9250, -1.7690, null);
        assertThat(assigned.isLiveTrackingActive()).isTrue();
        assertThat(assigned.estimateEta(nearPickup, NOW).leg()).isEqualTo("TO_PICKUP");
        assertThat(assigned.estimateEta(nearPickup, NOW).distanceRemainingMeters()).isBetween(400L, 600L);

        ActiveRunnerOrderView arrivedPickup = new ActiveRunnerOrderView(
                UUID.randomUUID(), "DGY-AAA112", UUID.randomUUID(), UUID.randomUUID(),
                FulfillmentMode.ON_DEMAND, OrderStatus.ARRIVED_PICKUP, 4.9120, -1.7555, 4.9250, -1.7690, null);
        EtaCalculator.EtaEstimate atPickup = arrivedPickup.estimateEta(nearPickup, NOW);
        assertThat(atPickup.leg()).isEqualTo("AT_PICKUP");
        assertThat(atPickup.distanceRemainingMeters()).isGreaterThan(1500L);

        ActiveRunnerOrderView inTransit = new ActiveRunnerOrderView(
                UUID.randomUUID(), "DGY-AAA113", UUID.randomUUID(), UUID.randomUUID(),
                FulfillmentMode.ON_DEMAND, OrderStatus.IN_TRANSIT, 4.9120, -1.7555, 4.9250, -1.7690, null);
        assertThat(inTransit.estimateEta(nearPickup, NOW).leg()).isEqualTo("TO_DROPOFF");

        // Arrived at dropoff and still nearby (<= 150m) -> AT_DROPOFF, 0 min
        ActiveRunnerOrderView atDropoff = new ActiveRunnerOrderView(
                UUID.randomUUID(), "DGY-AAA114", UUID.randomUUID(), UUID.randomUUID(),
                FulfillmentMode.ON_DEMAND, OrderStatus.IN_TRANSIT, 4.9120, -1.7555, 4.9250, -1.7690, NOW.minusSeconds(30));
        EtaCalculator.EtaEstimate atDropoffEstimate = atDropoff.estimateEta(nearDropoff, NOW);
        assertThat(atDropoffEstimate.leg()).isEqualTo("AT_DROPOFF");
        assertThat(atDropoffEstimate.etaMinutes()).isZero();

        // If runner drifted far (> 150m) after marking arrivedDropoff -> falls back to real TO_DROPOFF ETA
        EtaCalculator.EtaEstimate driftedAway = atDropoff.estimateEta(nearPickup, NOW);
        assertThat(driftedAway.leg()).isEqualTo("TO_DROPOFF");
        assertThat(driftedAway.etaMinutes()).isPositive();

        // CORRIDOR_TRIP orders are NEVER live-tracked
        ActiveRunnerOrderView corridor = new ActiveRunnerOrderView(
                UUID.randomUUID(), "DGY-COR115", UUID.randomUUID(), UUID.randomUUID(),
                FulfillmentMode.CORRIDOR_TRIP, OrderStatus.ASSIGNED, 4.9091, -1.7564, 4.9091, -1.7564, null);
        assertThat(corridor.isLiveTrackingActive()).isFalse();
    }

    @Test
    void validatesAllCoordinateBoundsAndNormalizesHeadingAndSpeed() {
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(Double.NaN, -1.75))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(Double.NEGATIVE_INFINITY, -1.75))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(91.0, -1.75))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(-90.1, -1.75))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(4.9, Double.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(4.9, 181.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EtaCalculator.validateFiniteCoordinates(4.9, -181.0))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(EtaCalculator.normalizeHeading(360.0)).isEqualTo(0.0);
        assertThat(EtaCalculator.normalizeHeading(-90.0)).isEqualTo(270.0);
        assertThat(EtaCalculator.normalizeHeading(142.34)).isEqualTo(142.3);
        assertThat(EtaCalculator.normalizeHeading(Double.NaN)).isNull();

        assertThat(EtaCalculator.normalizeSpeed(-1.0)).isNull();
        assertThat(EtaCalculator.normalizeSpeed(Double.POSITIVE_INFINITY)).isNull();
        assertThat(EtaCalculator.normalizeSpeed(85.0)).isEqualTo(60.0);
        assertThat(EtaCalculator.normalizeSpeed(7.456)).isEqualTo(7.46);
    }
}
