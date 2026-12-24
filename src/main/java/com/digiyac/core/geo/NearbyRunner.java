package com.digiyac.core.geo;

import java.util.UUID;

public record NearbyRunner(
        UUID runnerId,
        double distanceMeters,
        double lat,
        double lng
) {
}
