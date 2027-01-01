package com.digiyac.core.dispatch.service;

import com.digiyac.core.dispatch.dto.OrderTrackingUpdateResponse;

import java.util.UUID;

/**
 * Publishes real-time courier telemetry and dynamic ETA updates to order participants.
 */
public interface TrackingTelemetryPublisher {

    void publishTrackingUpdate(UUID orderId, UUID requesterId, OrderTrackingUpdateResponse update);
}
