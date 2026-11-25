package com.digiyac.core.delivery;

import com.digiyac.core.delivery.service.GeoDistance;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeoDistanceTest {

    @Test
    void computesAccurateCampusMeters() {
        double sameSpot = GeoDistance.distanceMeters(6.5179, 3.3967, 6.5179, 3.3967);
        assertThat(sameSpot).isZero();

        // ~285 meters across campus
        double acrossCampus = GeoDistance.distanceMeters(6.5179, 3.3967, 6.5194, 3.3988);
        assertThat(acrossCampus).isBetween(260.0, 320.0);
    }

    @Test
    void rejectsInvalidCoordinates() {
        assertThatThrownBy(() -> GeoDistance.validateCoordinates(91.0, 3.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoDistance.validateCoordinates(6.5, -181.0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
