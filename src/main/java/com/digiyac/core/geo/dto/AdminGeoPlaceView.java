package com.digiyac.core.geo.dto;

import java.time.Instant;
import java.util.UUID;

public record AdminGeoPlaceView(
        UUID id,
        String name,
        String aliases,
        String category,
        String area,
        String city,
        String region,
        String digitalAddress,
        double lat,
        double lng,
        int popularityScore,
        String source,
        boolean active,
        Instant updatedAt
) {
}
