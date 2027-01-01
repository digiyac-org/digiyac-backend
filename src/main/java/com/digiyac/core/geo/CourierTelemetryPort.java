package com.digiyac.core.geo;

import java.util.Optional;
import java.util.UUID;

/**
 * Port for storing and reading ephemeral courier GPS telemetry (backed by Redis TTL keys).
 */
public interface CourierTelemetryPort {

    void recordTelemetry(UUID runnerId, CourierTelemetry telemetry);

    Optional<CourierTelemetry> findLatestTelemetry(UUID runnerId);

    void clearTelemetry(UUID runnerId);
}
