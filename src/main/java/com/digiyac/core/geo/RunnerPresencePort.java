package com.digiyac.core.geo;

import java.util.List;
import java.util.UUID;

/**
 * Cross-module spatial presence port exposed by {@code geo} to {@code dispatch}.
 */
public interface RunnerPresencePort {

    void markOnline(UUID universityId, UUID runnerId, double lat, double lng);

    void markOffline(UUID universityId, UUID runnerId);

    boolean isOnline(UUID runnerId);

    List<NearbyRunner> findNearbyOnlineRunners(
            UUID universityId,
            double lat,
            double lng,
            double radiusMeters,
            int limit
    );
}
